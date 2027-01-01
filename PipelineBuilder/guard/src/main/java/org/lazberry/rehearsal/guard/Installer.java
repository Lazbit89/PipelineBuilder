package org.lazberry.rehearsal.guard;

import net.bytebuddy.ByteBuddy;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.dynamic.scaffold.TypeValidation;
import net.bytebuddy.utility.JavaModule;

import java.lang.instrument.Instrumentation;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.none;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/** Puts the hooks into the JDK, and refuses to continue if one of them did not land. */
public final class Installer {
	private record Hook(String type, String method, Class<?>[] parameters, Class<?> advice) {}

	public static void install(String args, Instrumentation instrumentation) throws Exception {
		Guard.configure(args);

		var hooks = new ArrayList<Hook>();
		Class<?> fd = java.io.FileDescriptor.class;
		Class<?> address = java.net.InetAddress.class;
		Class<?> path = java.nio.file.Path.class;
		Class<?> family = java.net.ProtocolFamily.class;
		hooks.add(hook("sun.nio.ch.Net", "connect", Hooks.Connect.class, family, fd, address, int.class));
		hooks.add(hook("sun.nio.ch.Net", "bind", Hooks.Bind.class, family, fd, address, int.class));
		hooks.add(hook("sun.nio.ch.DatagramChannelImpl", "send", Hooks.Send.class,
				fd, java.nio.ByteBuffer.class, java.net.InetSocketAddress.class));
		hooks.add(hook("sun.nio.ch.UnixDomainSockets", "connect", Hooks.SocketFileConnect.class, fd, path));
		hooks.add(hook("sun.nio.ch.UnixDomainSockets", "bind", Hooks.SocketFileBind.class, fd, path));
		hooks.add(hook("java.lang.ProcessImpl", "start", Hooks.StartProcess.class,
				String[].class, java.util.Map.class, String.class, ProcessBuilder.Redirect[].class, boolean.class));
		if (System.getProperty("os.name").startsWith("Windows")) // elsewhere it goes through Net.connect
			hooks.add(hook("sun.nio.ch.WindowsAsynchronousSocketChannelImpl", "implConnect", Hooks.AsyncConnect.class,
					java.net.SocketAddress.class, Object.class, java.nio.channels.CompletionHandler.class));

		var landed = ConcurrentHashMap.<String>newKeySet();
		List<Throwable> errors = new ArrayList<>();
		AgentBuilder builder = new AgentBuilder.Default(new ByteBuddy().with(TypeValidation.DISABLED))
				.disableClassFormatChanges()
				.with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
				.with(new AgentBuilder.Listener.Adapter() {
					@Override
					public void onTransformation(TypeDescription type, ClassLoader loader, JavaModule module, boolean loaded, DynamicType dynamicType) {
						landed.add(type.getName());
					}

					@Override
					public void onError(String type, ClassLoader loader, JavaModule module, boolean loaded, Throwable error) {
						errors.add(error);
					}
				})
				.ignore(none());
		var locator = ClassFileLocator.ForClassLoader.ofSystemLoader();
		for (Hook hook : hooks)
			builder = builder.type(named(hook.type)).transform((type, description, loader, module, domain) -> type.visit(
					Advice.to(hook.advice, locator).on(named(hook.method).and(takesArguments(hook.parameters)))));
		builder.installOn(instrumentation);

		for (Hook hook : hooks)
			if (!landed.contains(hook.type)) errors.add(new IllegalStateException("not hooked: " + hook.type));
		if (!errors.isEmpty()) {
			var failure = new IllegalStateException("[rehearsal] the network guard could not be installed");
			errors.forEach(failure::addSuppressed);
			throw failure;
		}
	}

	/** Loads the class and checks that the exact method exists, so a changed JDK stops us instead of slipping through. */
	private static Hook hook(String type, String method, Class<?> advice, Class<?>... parameters) throws ReflectiveOperationException {
		Class.forName(type, true, null).getDeclaredMethod(method, parameters);
		return new Hook(type, method, parameters, advice);
	}

	private Installer() {}
}

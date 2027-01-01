package org.lazberry.rehearsal.guard;

import java.io.File;
import java.lang.instrument.Instrumentation;
import java.util.jar.JarFile;

/** Starts before the server. Any failure here stops the JVM, so a server never runs unguarded. */
public final class GuardAgent {
	public static void premain(String args, Instrumentation instrumentation) throws Exception {
		// JDK classes can only call the guard if the boot loader knows it.
		var self = new File(GuardAgent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
		instrumentation.appendToBootstrapClassLoaderSearch(new JarFile(self));
		Class.forName("org.lazberry.rehearsal.guard.Installer", true, null)
				.getMethod("install", String.class, Instrumentation.class)
				.invoke(null, args, instrumentation);
	}

	private GuardAgent() {}
}

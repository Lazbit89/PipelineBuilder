package org.lazberry.rehearsal.guard;

import java.io.IOException;
import java.io.Writer;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketAddress;
import java.net.SocketException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Decides whether the cloned server may reach an address. Everything not listed is blocked. */
public final class Guard {
	private record Rule(String host, int port, InetSocketAddress target) {}

	private static final InetAddress LOOPBACK;
	static {
		try {
			LOOPBACK = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
		} catch (java.net.UnknownHostException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	private static volatile Rule[] rules = {};
	private static Writer log;
	private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();
	// shortcut: a port stays "own" after it is closed, and TCP and UDP share the set; split them if a clone ever reuses a real service's port
	private static final Set<Integer> OWN_PORTS = ConcurrentHashMap.newKeySet();
	private static final Set<Path> OWN_SOCKETS = ConcurrentHashMap.newKeySet();

	private Guard() {}

	/** Args: {@code <log file>[|<host>:<port>=<port on 127.0.0.1>]...} */
	static void configure(String args) throws IOException {
		String[] parts = args.split("\\|");
		var parsed = new java.util.ArrayList<Rule>();
		for (int i = 1; i < parts.length; i++) {
			int equals = parts[i].lastIndexOf('=');
			int colon = parts[i].lastIndexOf(':', equals);
			int port = Integer.parseInt(parts[i].substring(colon + 1, equals));
			var target = new InetSocketAddress(LOOPBACK, Integer.parseInt(parts[i].substring(equals + 1)));
			for (InetAddress address : InetAddress.getAllByName(parts[i].substring(0, colon)))
				parsed.add(new Rule(key(address), port, target));
			parsed.add(new Rule(key(LOOPBACK), target.getPort(), target));
		}
		log = Files.newBufferedWriter(Path.of(parts[0]), StandardCharsets.UTF_8);
		rules = parsed.toArray(Rule[]::new);
	}

	/** Returns where the connection may go, or throws. */
	public static InetSocketAddress check(String kind, InetAddress address, int port) throws IOException {
		String host = key(address);
		for (Rule rule : rules)
			if (rule.port == port && rule.host.equals(host)) return rule.target;
		if (OWN_PORTS.contains(port) && isThisMachine(address)) return new InetSocketAddress(address, port);
		throw blocked(kind, address.getHostAddress() + ":" + port);
	}

	public static SocketAddress check(String kind, SocketAddress remote) throws IOException {
		// Unresolved or foreign address types fail in the JDK itself before anything is sent.
		if (!(remote instanceof InetSocketAddress inet) || inet.isUnresolved()) return remote;
		return check(kind, inet.getAddress(), inet.getPort());
	}

	public static void checkSocketFile(Path path) throws IOException {
		if (!OWN_SOCKETS.contains(path.toAbsolutePath().normalize())) throw blocked("UNIX", path.toString());
	}

	public static void checkProcess(String[] command) throws IOException {
		throw blocked("PROCESS", command.length == 0 ? "" : command[0]); // arguments may hold secrets
	}

	/** Nobody outside may reach the copy either: a real donation or vote must not end up in it. */
	public static InetAddress loopback(InetAddress address) {
		return address.isLoopbackAddress() ? address : LOOPBACK;
	}

	public static void own(InetSocketAddress local) {
		if (local != null) OWN_PORTS.add(local.getPort());
	}

	public static void own(Path path) {
		if (path != null) OWN_SOCKETS.add(path.toAbsolutePath().normalize());
	}

	/** Every loopback address is the same machine, and the scope id of an IPv6 address does not matter. */
	private static String key(InetAddress address) {
		if (address.isLoopbackAddress() || address.isAnyLocalAddress()) return "loopback";
		String host = address.getHostAddress();
		int scope = host.indexOf('%');
		return scope < 0 ? host : host.substring(0, scope);
	}

	private static boolean isThisMachine(InetAddress address) throws SocketException {
		return address.isLoopbackAddress() || address.isAnyLocalAddress() || NetworkInterface.getByInetAddress(address) != null;
	}

	private static IOException blocked(String kind, String target) {
		String line = kind + "\t" + target.replaceAll("[\\t\\r\\n]", " ") + "\t" + caller();
		if (SEEN.add(line)) {
			synchronized (SEEN) {
				try {
					log.write(line + "\n");
					log.flush();
				} catch (IOException e) {
					System.err.println("[rehearsal] cannot write the guard log: " + e);
				}
			}
		}
		return new ConnectException("[rehearsal] blocked " + kind + " " + target);
	}

	/** The nearest class on the stack outside the JDK; "unknown" when the JDK connects from a thread of its own. */
	private static String caller() {
		return StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(frames -> frames
				.map(StackWalker.StackFrame::getDeclaringClass)
				.filter(type -> type.getClassLoader() != null && type.getClassLoader() != ClassLoader.getPlatformClassLoader())
				.map(type -> source(type) + " " + type.getName())
				.findFirst().orElse("unknown"));
	}

	private static String source(Class<?> type) {
		CodeSource source = type.getProtectionDomain().getCodeSource();
		URL url = source == null ? null : source.getLocation();
		if (url == null) return "unknown";
		String path = java.net.URLDecoder.decode(url.getPath().replace("+", "%2B"), StandardCharsets.UTF_8);
		return path.substring(path.lastIndexOf('/', path.length() - 2) + 1);
	}
}

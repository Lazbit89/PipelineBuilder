package org.lazberry.rehearsal.guard;

import net.bytebuddy.asm.Advice;

import java.io.FileDescriptor;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;

/** Code that is copied into the JDK methods every connection passes through. */
final class Hooks {
	static final class Connect {
		@Advice.OnMethodEnter
		static void enter(@Advice.Argument(value = 2, readOnly = false) InetAddress address,
		                  @Advice.Argument(value = 3, readOnly = false) int port) throws IOException {
			InetSocketAddress allowed = Guard.check("CONNECT", address, port);
			address = allowed.getAddress();
			port = allowed.getPort();
		}
	}

	static final class AsyncConnect {
		@Advice.OnMethodEnter
		static void enter(@Advice.Argument(value = 0, readOnly = false) SocketAddress remote) throws IOException {
			remote = Guard.check("CONNECT", remote);
		}
	}

	static final class Send {
		@Advice.OnMethodEnter
		static void enter(@Advice.Argument(value = 2, readOnly = false) InetSocketAddress target) throws IOException {
			target = Guard.check("UDP", target.getAddress(), target.getPort());
		}
	}

	static final class Bind {
		@Advice.OnMethodEnter
		static void enter(@Advice.Argument(value = 2, readOnly = false) InetAddress address) {
			address = Guard.loopback(address);
		}

		@Advice.OnMethodExit
		static void exit(@Advice.Argument(1) FileDescriptor fd) throws IOException {
			Guard.own(sun.nio.ch.Net.localAddress(fd));
		}
	}

	static final class SocketFileConnect {
		@Advice.OnMethodEnter
		static void enter(@Advice.Argument(1) Path path) throws IOException {
			Guard.checkSocketFile(path);
		}
	}

	static final class SocketFileBind {
		@Advice.OnMethodExit
		static void exit(@Advice.Argument(1) Path path) {
			Guard.own(path);
		}
	}

	static final class StartProcess {
		@Advice.OnMethodEnter
		static void enter(@Advice.Argument(0) String[] command) throws IOException {
			Guard.checkProcess(command);
		}
	}

	private Hooks() {}
}

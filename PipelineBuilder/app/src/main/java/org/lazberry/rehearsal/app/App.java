package org.lazberry.rehearsal.app;

import javax.swing.JOptionPane;
import java.awt.Desktop;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/** Opens the window. Closing it ends the app, not a rehearsal: that runs on the server's computer. */
public final class App {
	/** With --serve it prints the address instead of opening a window. */
	public static void main(String[] args) throws Exception {
		Path home = Path.of(System.getProperty("user.home"), ".rehearsal");
		try {
			boolean serve = args.length > 0 && args[0].equals("--serve");
			Path edge = Stream.of("ProgramFiles(x86)", "ProgramFiles").map(System::getenv).filter(folder -> folder != null)
					.map(folder -> Path.of(folder, "Microsoft", "Edge", "Application", "msedge.exe")).filter(Files::exists).findFirst().orElse(null);
			if (!serve && !first(home, edge)) System.exit(0);
			var computers = new Computers(home.resolve("server.json"));
			var remote = new Remote(computers.current());
			var servers = new Servers(remote, jars("helper.jar", "{gson-*,server-tools}.jar"));
			var session = new Session(remote, servers, jars("engine.jar", "{gson,snakeyaml}-*.jar"), computers);
			var builds = new Builds(computers, home.resolve("gradle"));
			var workshop = new Workshop(computers);
			// The port can be given, so that a second app can be tried next to the user's.
			var ai = new Ai(new AiTools(session, servers, computers, builds, workshop, home.resolve("ai-log.jsonl")), workshop, computers, home, Integer.getInteger("ai.port", 47821));
			ai.resume();
			var window = new AtomicReference<Process>();
			var gone = new CountDownLatch(1);
			// Edge stays in the background after its window closes, so the page says when it goes.
			var web = new Web(session, servers, new Transfers(remote, servers), computers, builds, workshop, ai, () -> {
				gone.countDown();
				if (window.get() != null) window.get().destroy();
			});
			if (serve) {
				System.out.println(web.address());
				Thread.currentThread().join();
			}
			Files.writeString(home.resolve("address"), web.address());
			if (edge == null) {
				Desktop.getDesktop().browse(URI.create(web.address()));
				Thread.currentThread().join();
			}
			window.set(open(edge, home, web.address()));
			window.get().waitFor();
			// An Edge left over from before takes the window over and this process ends at once, so the page has the last word.
			while (web.seen() && !gone.await(1, TimeUnit.SECONDS)) {}
			web.stop();
			builds.cancel();
			System.exit(0);
		} catch (Exception e) {
			JOptionPane.showMessageDialog(null, e.getMessage() == null ? e.toString() : e.getMessage(), "PipelineBuilder", JOptionPane.ERROR_MESSAGE);
			System.exit(1);
		}
	}

	/** Its own profile, so the process lasts as long as the window. */
	private static Process open(Path edge, Path home, String address) throws IOException {
		return new ProcessBuilder(edge.toString(), "--app=" + address, "--user-data-dir=" + home.resolve("window"), "--no-first-run", "--disable-features=Translate", "--window-size=1280,820").start();
	}

	/** Two apps would fight over one Edge profile. @return false when one was running already; it has a window more then */
	private static boolean first(Path home, Path edge) throws Exception {
		Files.createDirectories(home);
		var file = FileChannel.open(home.resolve("lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
		for (int tries = 0; tries < 20; tries++) {
			lock = file.tryLock();
			if (lock != null) return true;
			try {
				String address = Files.readString(home.resolve("address"));
				String[] parts = address.split("#");
				var state = (HttpURLConnection) URI.create(parts[0] + "state").toURL().openConnection();
				state.setRequestProperty("X-Token", parts[1]); // also keeps it from ending when its window was just closed
				if (state.getResponseCode() == 200) {
					if (edge == null) Desktop.getDesktop().browse(URI.create(address));
					else open(edge, home, address).waitFor(5, TimeUnit.SECONDS);
					return false;
				}
			} catch (IOException e) {
				// It is just starting or ending.
			}
			Thread.sleep(500);
		}
		throw new IOException("The app is already running but does not answer. End PipelineBuilder in the Task Manager and open it again.");
	}

	/** Held until the app ends. */
	private static FileLock lock;

	/** What the server's computer runs lies next to the app's own jar. */
	private static List<Path> jars(String first, String libraries) throws Exception {
		Path lib = Path.of(App.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
		var jars = new ArrayList<>(List.of(lib.resolve(first)));
		try (var files = Files.newDirectoryStream(lib, libraries)) {
			files.forEach(jars::add);
		}
		return jars;
	}

	private App() {}
}

package org.lazberry.rehearsal.app;

import javax.swing.JOptionPane;
import java.awt.Desktop;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/** Opens the window. Closing it ends the app, not a rehearsal: that runs on the server's computer. */
public final class App {
	/** With --serve it prints the address instead of opening a window. */
	public static void main(String[] args) throws Exception {
		Path home = Path.of(System.getProperty("user.home"), ".rehearsal");
		try {
			var computers = new Computers(home.resolve("server.json"));
			var remote = new Remote(computers.current());
			var servers = new Servers(remote, jars("helper.jar", "{gson-*,server-tools}.jar"));
			var session = new Session(remote, servers, jars("engine.jar", "{gson,snakeyaml}-*.jar"), computers);
			var window = new AtomicReference<Process>();
			// Edge stays in the background after its window closes, so the page says when it goes.
			var web = new Web(session, servers, computers, () -> {
				if (window.get() != null) window.get().destroy();
			});
			if (args.length > 0 && args[0].equals("--serve")) {
				System.out.println(web.address());
				Thread.currentThread().join();
			}
			Path edge = Stream.of("ProgramFiles(x86)", "ProgramFiles").map(System::getenv).filter(folder -> folder != null)
					.map(folder -> Path.of(folder, "Microsoft", "Edge", "Application", "msedge.exe")).filter(Files::exists).findFirst().orElse(null);
			if (edge == null) {
				Desktop.getDesktop().browse(URI.create(web.address()));
				Thread.currentThread().join();
			}
			// Its own profile, so this process lasts as long as the window.
			window.set(new ProcessBuilder(edge.toString(), "--app=" + web.address(), "--user-data-dir=" + home.resolve("window"),
					"--no-first-run", "--window-size=1280,820").start());
			window.get().waitFor();
			web.stop();
			System.exit(0);
		} catch (Exception e) {
			JOptionPane.showMessageDialog(null, e.getMessage() == null ? e.toString() : e.getMessage(), "Plugin Rehearsal", JOptionPane.ERROR_MESSAGE);
			System.exit(1);
		}
	}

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

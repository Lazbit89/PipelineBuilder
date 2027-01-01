package org.lazberry.rehearsal.app;

import com.google.gson.Gson;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Brings files to and from the servers, next to the connection that everything else uses, so that big ones hold nothing up. */
final class Transfers {
	/** What the helper says about a file to download. @param path the real one on the computer */
	record Ready(String path, String name, boolean folder, long bytes) {}

	private static final String JAVA = "exec java -Xmx64m -XX:+UseSerialGC -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp 'helper/current/*' org.lazberry.rehearsal.helper.Main ";
	private final Remote remote;
	private final Servers servers;
	private final Map<String, Ready> tickets = new ConcurrentHashMap<>();
	/** Takes one file after another, because a connection for each would make a folder of small ones slow. */
	private Process receiver;
	private BufferedReader answers;
	private Settings of;

	Transfers(Remote remote, Servers servers) {
		this.remote = remote;
		this.servers = servers;
	}

	/** @param bytes how long the file is; only a whole one is put in its place; @param last whether no other follows */
	synchronized void upload(InputStream file, long bytes, String id, String path, boolean replace, boolean last) throws Exception {
		boolean good = false;
		try {
			if (receiver == null || !receiver.isAlive() || of != remote.settings()) open();
			boolean sent = send(file, bytes);
			String name = answer();
			if (!sent || name == null) throw new IOException("The file did not arrive.");
			servers.ask(new Gson().toJson(Map.of("op", "filePlace", "id", id, "path", path, "upload", name, "replace", replace)));
			good = true;
		} finally {
			if (!good || last) close();
		}
	}

	/** @return false if the other side is gone; it then says why */
	private boolean send(InputStream file, long bytes) throws IOException {
		var out = new DataOutputStream(receiver.getOutputStream());
		byte[] part = new byte[1 << 16];
		try {
			out.writeLong(bytes);
		} catch (IOException e) {
			return false;
		}
		for (long left = bytes; left > 0; ) {
			int n = file.read(part, 0, (int) Math.min(left, part.length));
			if (n < 0) throw new IOException("The upload was cut off.");
			try {
				out.write(part, 0, n);
			} catch (IOException e) {
				return false;
			}
			left -= n;
		}
		try {
			out.flush();
		} catch (IOException e) {
			return false;
		}
		return true;
	}

	private String answer() throws Exception {
		var said = new StringBuilder();
		for (String line; (line = answers.readLine()) != null; ) {
			if (line.startsWith("file ")) return line.substring(5);
			said.append(line).append('\n');
		}
		throw new IOException(said.indexOf("No space left") >= 0 ? "The disk of the computer is full." : remote.problem(receiver.waitFor(), said.toString()));
	}

	private void open() throws IOException {
		close();
		of = remote.settings();
		receiver = remote.talk(JAVA + "receive helper/uploads");
		answers = new BufferedReader(receiver.inputReader(StandardCharsets.UTF_8));
	}

	private void close() {
		if (receiver != null) receiver.destroy();
		receiver = null;
	}

	/** @return what lets the browser fetch this file once: its own downloads cannot carry the token of the page */
	String ticket(String id, String path) throws Exception {
		var ready = new Gson().fromJson(servers.ask(new Gson().toJson(Map.of("op", "filePath", "id", id, "path", path))), Ready.class);
		String ticket = HexFormat.of().formatHex(new SecureRandom().generateSeed(24));
		tickets.put(ticket, ready);
		return ticket;
	}

	/** @return null if there is no such ticket, or not any more */
	Ready redeem(String ticket) { return tickets.remove(ticket); }

	/** Writes a file, or a folder as a ZIP. Fails if anything is missing at the end. */
	void download(Ready file, OutputStream to) throws Exception {
		String path = Base64.getUrlEncoder().withoutPadding().encodeToString(file.path().getBytes(StandardCharsets.UTF_8));
		var process = remote.talk(JAVA + "send " + path + " 2>/dev/null");
		try (var in = process.getInputStream()) {
			if (file.folder()) {
				in.transferTo(to);
				if (process.waitFor() != 0) throw new IOException("The folder could not be read completely.");
				return;
			}
			byte[] part = new byte[1 << 16];
			// A log may have grown since. The browser was told how much comes.
			for (long left = file.bytes(); left > 0; ) {
				int n = in.read(part, 0, (int) Math.min(left, part.length));
				if (n < 0) throw new IOException("The file could not be read completely.");
				to.write(part, 0, n);
				left -= n;
			}
		} finally {
			process.destroy();
		}
	}
}

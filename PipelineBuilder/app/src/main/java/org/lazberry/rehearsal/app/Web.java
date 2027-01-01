package org.lazberry.rehearsal.app;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executors;

/** Serves the page to this computer only. Requests need a token, so other web pages cannot start anything. */
final class Web {
	private record Asked(String ssh, String name, String key, String password, boolean trust) {}

	private final Session session;
	private final Servers servers;
	private final Transfers transfers;
	private final Computers computers;
	private final Builds builds;
	private final Workshop workshop;
	private final Ai ai;
	private final HttpServer server;
	private final Runnable closed;
	private volatile long lastSeen = System.nanoTime();
	private final String token = HexFormat.of().formatHex(new SecureRandom().generateSeed(24));

	/** @param closed called when the window is gone */
	Web(Session session, Servers servers, Transfers transfers, Computers computers, Builds builds, Workshop workshop, Ai ai, Runnable closed) throws IOException {
		this.session = session;
		this.servers = servers;
		this.transfers = transfers;
		this.computers = computers;
		this.builds = builds;
		this.workshop = workshop;
		this.ai = ai;
		this.closed = closed;
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", this::handle);
		server.createContext("/download", this::download);
		server.start();
	}

	String address() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/#" + token; }

	/** Whether a page may still be open. A hidden one asks only once a minute. */
	boolean seen() { return System.nanoTime() - lastSeen < 90_000_000_000L; }

	void stop() { server.stop(0); }

	private void handle(HttpExchange exchange) throws IOException {
		try (exchange) {
			try {
				answer(exchange);
			} catch (Exception e) {
				send(exchange, 500, "text/plain", e.getMessage() == null ? e.toString() : e.getMessage());
			}
		}
	}

	/** Left open when it fails: then the browser sees that the file is not whole. */
	private void download(HttpExchange exchange) throws IOException {
		var file = transfers.redeem(query(exchange, "ticket"));
		if (file == null) {
			try (exchange) {
				send(exchange, 404, "text/plain", "There is no such address.");
			}
			return;
		}
		String name = URLEncoder.encode(file.name(), StandardCharsets.UTF_8).replace("+", "%20");
		exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
		exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename*=UTF-8''" + name);
		exchange.getResponseHeaders().set("Cache-Control", "no-store");
		exchange.sendResponseHeaders(200, file.zip() ? 0 : file.bytes() == 0 ? -1 : file.bytes());
		try {
			transfers.download(file, exchange.getResponseBody());
		} catch (IOException e) {
			throw e;
		} catch (Exception e) {
			throw new IOException(e);
		}
		exchange.close();
	}

	private void answer(HttpExchange exchange) throws Exception {
		String call = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
		if (call.equals("GET /")) {
			send(exchange, 200, "text/html", resource("/index.html"));
			return;
		}
		String given = exchange.getRequestHeaders().getFirst("X-Token");
		if (given == null || !MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
			send(exchange, 403, "text/plain", "Open this in the app window.");
			return;
		}
		switch (call) {
			case "POST /close" -> {
				long asked = System.nanoTime();
				lastSeen = asked;
				send(exchange, 200, "text/plain", "");
				Thread.sleep(3000);
				if (lastSeen == asked) closed.run(); // a reload would have asked again by now
			}
			case "GET /state" -> {
				lastSeen = System.nanoTime();
				send(exchange, 200, "application/json", new Gson().toJson(session.state()));
			}
			case "GET /ko.tsv" -> send(exchange, 200, "text/plain", resource("/ko.tsv"));
			case "GET /result" -> send(exchange, 200, "application/json", session.result(query(exchange, "id")));
			case "POST /servers" -> {
				byte[] request = exchange.getRequestBody().readNBytes(8_000_000); // a text file fits in
				send(exchange, 200, "application/json", servers.ask(new String(request, StandardCharsets.UTF_8)));
			}
			case "POST /upload" -> {
				long bytes = Long.parseLong(exchange.getRequestHeaders().getFirst("Content-Length"));
				transfers.upload(exchange.getRequestBody(), bytes, query(exchange, "id"), query(exchange, "path"), "true".equals(query(exchange, "replace")), "true".equals(query(exchange, "last")));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /ticket" -> send(exchange, 200, "text/plain", transfers.ticket(new String(exchange.getRequestBody().readNBytes(8_000_000), StandardCharsets.UTF_8)));
			case "POST /unzip" -> {
				var process = transfers.unzip(query(exchange, "id"), query(exchange, "path"));
				exchange.sendResponseHeaders(200, 0);
				// Closing the page's request ends this, and with it the unpacking.
				try (var from = process.getInputStream(); var to = exchange.getResponseBody()) {
					byte[] part = new byte[1024];
					for (int n; (n = from.read(part)) > 0; to.flush()) to.write(part, 0, n);
				} finally {
					process.destroy();
				}
			}
			case "POST /connect" -> {
				// In the body, since addresses with a password in them end up in logs.
				var asked = new Gson().fromJson(new String(exchange.getRequestBody().readNBytes(10_000), StandardCharsets.UTF_8), Asked.class);
				send(exchange, 200, "application/json", new Gson().toJson(session.connect(asked.ssh, asked.name, asked.key, asked.password, asked.trust)));
			}
			case "POST /deploy", "POST /revert" -> {
				session.deploy(call.substring(6), query(exchange, "id"), query(exchange, "what"));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /select" -> {
				session.select(query(exchange, "id"));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /forget" -> {
				session.forget(query(exchange, "ssh"));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /rename" -> {
				computers.rename(query(exchange, "ssh"), query(exchange, "name"));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /language" -> {
				computers.speak(query(exchange, "code"));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /motion" -> {
				computers.move("true".equals(query(exchange, "on")));
				send(exchange, 200, "text/plain", "");
			}
			case "GET /ai" -> send(exchange, 200, "application/json", new Gson().toJson(ai.state()));
			case "POST /ai" -> {
				ai.turn("true".equals(query(exchange, "on")));
				send(exchange, 200, "application/json", new Gson().toJson(ai.state()));
			}
			case "GET /muted" -> send(exchange, 200, "application/json", computers.muted());
			case "POST /mute" -> {
				String key = new String(exchange.getRequestBody().readNBytes(10_000), StandardCharsets.UTF_8);
				computers.mute(query(exchange, "id"), key, "true".equals(query(exchange, "on")));
				send(exchange, 200, "text/plain", "");
			}
			case "GET /projects" -> send(exchange, 200, "application/json", new Gson().toJson(builds.state(query(exchange, "folder"), query(exchange, "from"))));
			case "GET /projects/found" -> send(exchange, 200, "application/json", new Gson().toJson(builds.found()));
			case "POST /projects/add" -> send(exchange, 200, "application/json", new Gson().toJson(builds.add(query(exchange, "folder"))));
			case "POST /projects/remove" -> {
				builds.remove(query(exchange, "folder"));
				send(exchange, 200, "text/plain", "");
			}
			case "GET /projects/options" -> send(exchange, 200, "application/json", new Gson().toJson(workshop.options()));
			case "GET /projects/libraries" -> send(exchange, 200, "application/json", new Gson().toJson(Libraries.ALL));
			case "GET /projects/folders" -> send(exchange, 200, "application/json", new Gson().toJson(Workshop.folders(query(exchange, "path"))));
			case "GET /projects/about" -> send(exchange, 200, "application/json", new Gson().toJson(workshop.about(query(exchange, "folder"))));
			case "POST /projects/start" -> send(exchange, 200, "application/json", new Gson().toJson(workshop.plan(body(exchange, Starter.Order.class))));
			case "POST /projects/make" -> send(exchange, 200, "application/json", new Gson().toJson(workshop.make(body(exchange, Starter.Order.class))));
			case "POST /projects/plan" -> send(exchange, 200, "application/json", new Gson().toJson(workshop.plan(query(exchange, "folder"), body(exchange, Workshop.Ask.class))));
			case "POST /projects/apply" -> {
				workshop.apply(query(exchange, "folder"), body(exchange, Workshop.Ask.class), query(exchange, "shown"));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /projects/undo" -> {
				workshop.undo(query(exchange, "folder"));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /projects/open" -> {
				builds.open(query(exchange, "folder"), query(exchange, "file"), query(exchange, "line"), "true".equals(query(exchange, "explorer")));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /source" -> {
				var frames = new Gson().fromJson(new String(exchange.getRequestBody().readNBytes(100_000), StandardCharsets.UTF_8), Sources.Frame[].class);
				send(exchange, 200, "application/json", new Gson().toJson(builds.places(List.of(frames))));
			}
			case "POST /build" -> {
				builds.start(query(exchange, "folder"));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /build/cancel" -> {
				builds.cancel();
				send(exchange, 200, "text/plain", "");
			}
			case "GET /build/jar" -> send(exchange, 200, "application/java-archive", Files.readAllBytes(builds.jar(query(exchange, "folder"), query(exchange, "index"))));
			case "POST /cancel" -> {
				session.cancel();
				send(exchange, 200, "text/plain", "");
			}
			case "POST /needs" -> {
				Path jar = Files.createTempFile("rehearsal", ".jar");
				try {
					try (var out = Files.newOutputStream(jar)) {
						exchange.getRequestBody().transferTo(out);
					}
					var request = new com.google.gson.JsonObject();
					request.addProperty("op", "plugins");
					request.addProperty("id", query(exchange, "id"));
					var server = new Gson().fromJson(servers.ask(request.toString()), Needs.Server.class);
					send(exchange, 200, "application/json", new Gson().toJson(Needs.check(jar, server)));
				} finally {
					Files.delete(jar);
				}
			}
			case "POST /start" -> {
				Path jar = Files.createTempFile("rehearsal", ".jar");
				try (var out = Files.newOutputStream(jar)) {
					exchange.getRequestBody().transferTo(out);
				}
				if (session.start(jar, query(exchange, "name"), "true".equals(query(exchange, "quick")), "true".equals(query(exchange, "native")))) {
					send(exchange, 200, "text/plain", "");
				} else {
					Files.delete(jar);
					send(exchange, 409, "text/plain", "A rehearsal is already running.");
				}
			}
			default -> send(exchange, 404, "text/plain", "There is no such address.");
		}
	}

	private static <T> T body(HttpExchange exchange, Class<T> type) throws IOException {
		return new Gson().fromJson(new String(exchange.getRequestBody().readNBytes(100_000), StandardCharsets.UTF_8), type);
	}

	private static String resource(String name) throws IOException {
		try (var in = Web.class.getResourceAsStream(name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static String query(HttpExchange exchange, String name) {
		String query = exchange.getRequestURI().getRawQuery();
		if (query != null)
			for (String pair : query.split("&"))
				if (pair.startsWith(name + "=")) return URLDecoder.decode(pair.substring(name.length() + 1), StandardCharsets.UTF_8);
		return "";
	}

	private static void send(HttpExchange exchange, int code, String type, String body) throws IOException {
		send(exchange, code, type + "; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
	}

	private static void send(HttpExchange exchange, int code, String type, byte[] bytes) throws IOException {
		exchange.getResponseHeaders().set("Content-Type", type);
		exchange.getResponseHeaders().set("Cache-Control", "no-store");
		exchange.getResponseHeaders().set("X-Frame-Options", "DENY");
		exchange.sendResponseHeaders(code, bytes.length == 0 ? -1 : bytes.length);
		if (bytes.length > 0) exchange.getResponseBody().write(bytes);
	}
}

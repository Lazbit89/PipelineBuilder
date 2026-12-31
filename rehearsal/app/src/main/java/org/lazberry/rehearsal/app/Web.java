package org.lazberry.rehearsal.app;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.concurrent.Executors;

/** Serves the page to this computer only. Requests need a token, so other web pages cannot start anything. */
final class Web {
	private final Session session;
	private final Servers servers;
	private final HttpServer server;
	private final Runnable closed;
	private volatile long lastSeen;
	private final String token = HexFormat.of().formatHex(new SecureRandom().generateSeed(24));

	/** @param closed called when the window is gone */
	Web(Session session, Servers servers, Runnable closed) throws IOException {
		this.session = session;
		this.servers = servers;
		this.closed = closed;
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", this::handle);
		server.start();
	}

	String address() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/#" + token; }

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

	private void answer(HttpExchange exchange) throws Exception {
		String call = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
		if (call.equals("GET /")) {
			try (var page = Web.class.getResourceAsStream("/index.html")) {
				send(exchange, 200, "text/html", new String(page.readAllBytes(), StandardCharsets.UTF_8));
			}
			return;
		}
		String given = exchange.getRequestHeaders().getFirst("X-Token");
		if (given == null || !MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
			send(exchange, 403, "text/plain", "앱 창에서 열어 주세요.");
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
			case "GET /result" -> send(exchange, 200, "application/json", session.result(query(exchange, "id")));
			case "POST /servers" -> {
				byte[] request = exchange.getRequestBody().readNBytes(100_000);
				send(exchange, 200, "application/json", servers.ask(new String(request, StandardCharsets.UTF_8)));
			}
			case "POST /connect" -> send(exchange, 200, "application/json",
					new Gson().toJson(session.connect(query(exchange, "ssh").strip(), "true".equals(query(exchange, "trust")))));
			case "POST /deploy", "POST /revert" -> {
				session.deploy(call.substring(6), query(exchange, "id"), query(exchange, "what"));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /select" -> {
				session.select(query(exchange, "id"));
				send(exchange, 200, "text/plain", "");
			}
			case "POST /cancel" -> {
				session.cancel();
				send(exchange, 200, "text/plain", "");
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
					send(exchange, 409, "text/plain", "이미 리허설이 실행 중입니다.");
				}
			}
			default -> send(exchange, 404, "text/plain", "없는 주소입니다.");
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
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
		exchange.getResponseHeaders().set("Cache-Control", "no-store");
		exchange.getResponseHeaders().set("X-Frame-Options", "DENY");
		exchange.sendResponseHeaders(code, bytes.length == 0 ? -1 : bytes.length);
		if (bytes.length > 0) exchange.getResponseBody().write(bytes);
	}
}

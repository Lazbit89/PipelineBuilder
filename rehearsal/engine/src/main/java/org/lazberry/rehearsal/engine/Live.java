package org.lazberry.rehearsal.engine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Pattern;

/**
 * Keeps a running server from writing its worlds while they are copied. Should this process die meanwhile, the helper
 * turns the saving on again.
 */
final class Live implements AutoCloseable {
	private static final int ANSWER_SECONDS = 60, SAVE_SECONDS = 300;

	private final HelperLink helper;
	private final long startedAt;
	private boolean paused;

	/** @param running the server as the helper sees it, which is on */
	Live(HelperLink helper, HelperLink.Server running) {
		this.helper = helper;
		startedAt = running.startedAt();
	}

	/** Has everything written to disk, and nothing after that. */
	void pause() throws Exception {
		long from = end();
		paused = true; // even if the answer gets lost
		helper.order("freeze", "" + ProcessHandle.current().pid());
		if (await(from, "Automatic saving is now disabled|Saving is already turned off", ANSWER_SECONDS).startsWith("Saving")) {
			// Not ours to turn on again.
			helper.order("thaw", "keep");
			paused = false;
			throw new Stop("월드 자동 저장이 이미 꺼져 있습니다. 다른 백업이 진행 중이면 끝난 뒤에 하고, 아니면 콘솔에 save-on을 입력한 뒤 다시 하세요.");
		}
		from = end();
		helper.order("send", "save-all flush");
		await(from, "Saved the game", SAVE_SECONDS);
	}

	/** Throws when the server was restarted while it was copied. */
	void check() throws Exception {
		var now = helper.server();
		if (!now.status().equals("ON") || now.startedAt() != startedAt) throw new Stop("복사하는 동안 서버가 꺼지거나 재시작되었습니다. 켜진 뒤에 다시 하세요.");
	}

	/** Lets the server save again, and makes sure that it does. */
	@Override
	public void close() throws Exception {
		if (!paused) return;
		for (int attempt = 0; ; attempt++) {
			var now = helper.server(); // waits for a helper that is being replaced
			if (now.status().equals("OFF") || now.startedAt() != startedAt) break; // a new start saves by itself
			long from = end();
			try {
				helper.order("thaw");
				await(from, "Automatic saving is now enabled|Saving is already turned on", ANSWER_SECONDS);
				break;
			} catch (IOException | Stop e) {
				if (attempt == 2) throw new Stop("월드 자동 저장이 다시 켜졌는지 확인하지 못했습니다. 콘솔에 save-on을 입력하세요.");
			}
		}
		paused = false;
	}

	private long end() throws IOException { return Files.size(helper.console()); }

	private String await(long from, String answers, int seconds) throws Exception {
		long until = System.nanoTime() + seconds * 1_000_000_000L;
		while (System.nanoTime() < until) {
			String found = answer(Files.readAllBytes(helper.console()), from, answers);
			if (found != null) return found;
			check();
			Thread.sleep(200);
		}
		throw new Stop("서버가 " + seconds + "초 안에 저장 명령에 답하지 않았습니다.");
	}

	/** The server's own answer after that place, not a player who writes the same. */
	static String answer(byte[] console, long from, String answers) {
		int start = from > console.length ? 0 : (int) from; // the helper empties a console that got too long
		var line = Pattern.compile("(?m)^\\[[\\d:]+ INFO]: (" + answers + ")\\s*$")
				.matcher(new String(console, start, console.length - start, StandardCharsets.UTF_8).replaceAll("\u001B\\[[;\\d]*m", ""));
		return line.find() ? line.group(1) : null;
	}
}

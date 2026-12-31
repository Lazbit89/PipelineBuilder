package org.lazberry.rehearsal.engine;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** What the user fills in once. Times are seconds. */
public record Config(String server, String java, String jar, List<String> jvmArgs, String work,
                     Integer startup, Integer settle, Integer measure, Integer spareMemoryMb,
                     MySql mysql, Redis redis) {

	// shortcut: one account for every database; make this a list when a server uses several
	/** @param address the real one, as host:port; @param passwordEnv the environment variable that holds the password */
	record MySql(String address, String user, String passwordEnv, List<String> databases, String mysqld, String mysql, String mysqldump) {
		String password() { return secret(passwordEnv); }
	}

	record Redis(String address, String passwordEnv, String server, String cli) {
		String password() { return passwordEnv == null ? "" : secret(passwordEnv); }
	}

	private static String secret(String variable) {
		String value = System.getenv(variable);
		if (value == null) throw new Stop("환경 변수 " + variable + "에 비밀번호를 넣고 실행하세요.");
		return value;
	}

	public Config {
		startup = startup == null ? 300 : startup;
		settle = settle == null ? 60 : settle;
		measure = measure == null ? 180 : measure;
		spareMemoryMb = spareMemoryMb == null ? 2048 : spareMemoryMb;
	}

	/** Finds errors and plugins that are off; too short for lag. */
	Config quick() { return new Config(server, java, jar, jvmArgs, work, startup, 10, 20, spareMemoryMb, mysql, redis); }

	private static final String ADDRESS = "[A-Za-z0-9._-]+:\\d{1,5}";

	static Config read(Path file) throws IOException {
		Config config;
		try {
			config = new Gson().fromJson(Files.readString(file), Config.class);
		} catch (JsonParseException e) {
			throw new Stop("설정 파일을 읽을 수 없습니다: " + e.getMessage());
		}
		if (config == null || config.server == null || config.java == null || config.jar == null || config.jvmArgs == null || config.work == null)
			throw new Stop("설정 파일에 server, java, jar, jvmArgs, work가 모두 있어야 합니다.");
		if (config.mysql != null) {
			MySql mysql = config.mysql;
			if (mysql.address == null || mysql.user == null || mysql.passwordEnv == null || mysql.databases == null || mysql.databases.isEmpty()
					|| mysql.mysqld == null || mysql.mysql == null || mysql.mysqldump == null)
				throw new Stop("mysql 설정에 address, user, passwordEnv, databases, mysqld, mysql, mysqldump가 모두 있어야 합니다.");
			if (!mysql.address.matches(ADDRESS)) throw new Stop("MySQL 주소는 호스트:포트 형식이어야 합니다: " + mysql.address);
			for (String name : mysql.databases)
				if (!name.matches("[A-Za-z0-9_-]+")) throw new Stop("DB 이름에 쓸 수 없는 글자가 있습니다: " + name);
		}
		if (config.redis != null) {
			if (config.redis.address == null || config.redis.server == null || config.redis.cli == null)
				throw new Stop("redis 설정에 address, server, cli가 모두 있어야 합니다.");
			if (!config.redis.address.matches(ADDRESS)) throw new Stop("Redis 주소는 호스트:포트 형식이어야 합니다: " + config.redis.address);
		}
		return config;
	}

	Path serverFolder() { return Path.of(server).toAbsolutePath().normalize(); }

	Path workFolder() { return Path.of(work).toAbsolutePath().normalize(); }

	Path javaHome() { return Path.of(java).toAbsolutePath().normalize().getParent().getParent(); }

	/** The largest heap the server may take, in MB. */
	long maxHeapMb() {
		for (String arg : jvmArgs) {
			if (!arg.startsWith("-Xmx")) continue;
			String size = arg.substring(4).toLowerCase();
			try {
				long number = Long.parseLong(size.replaceAll("[kmg]$", ""));
				return switch (size.charAt(size.length() - 1)) {
					case 'g' -> number * 1024;
					case 'm' -> number;
					case 'k' -> number / 1024;
					default -> number / 1048576;
				};
			} catch (RuntimeException e) {
				throw new Stop("-Xmx 값을 읽을 수 없습니다: " + arg);
			}
		}
		throw new Stop("jvmArgs에 -Xmx가 있어야 합니다. 메모리가 충분한지 확인할 때 씁니다.");
	}
}

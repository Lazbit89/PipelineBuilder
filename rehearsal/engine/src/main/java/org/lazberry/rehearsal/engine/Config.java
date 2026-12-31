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
		if (value == null) throw new Stop("Put the password into the environment variable " + variable + " and run it again.");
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
			throw new Stop("Could not read the settings file: " + e.getMessage());
		}
		if (config == null || config.server == null || config.java == null || config.jar == null || config.jvmArgs == null || config.work == null)
			throw new Stop("The settings file needs server, java, jar, jvmArgs and work.");
		if (config.mysql != null) {
			MySql mysql = config.mysql;
			if (mysql.address == null || mysql.user == null || mysql.passwordEnv == null || mysql.databases == null || mysql.databases.isEmpty()
					|| mysql.mysqld == null || mysql.mysql == null || mysql.mysqldump == null)
				throw new Stop("The mysql settings need address, user, passwordEnv, databases, mysqld, mysql and mysqldump.");
			if (!mysql.address.matches(ADDRESS)) throw new Stop("The MySQL address must be host:port: " + mysql.address);
			for (String name : mysql.databases)
				if (!name.matches("[A-Za-z0-9_-]+")) throw new Stop("A database name has characters that cannot be used: " + name);
		}
		if (config.redis != null) {
			if (config.redis.address == null || config.redis.server == null || config.redis.cli == null)
				throw new Stop("The redis settings need address, server and cli.");
			if (!config.redis.address.matches(ADDRESS)) throw new Stop("The Redis address must be host:port: " + config.redis.address);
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
				throw new Stop("Could not read the -Xmx value: " + arg);
			}
		}
		throw new Stop("jvmArgs needs -Xmx. It is used to check that there is enough memory.");
	}
}

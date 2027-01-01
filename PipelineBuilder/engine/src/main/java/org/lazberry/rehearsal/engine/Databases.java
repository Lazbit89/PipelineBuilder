package org.lazberry.rehearsal.engine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Stand-ins for the server's MySQL and Redis. The real ones are only read, once, in {@link #copyOriginals}. */
final class Databases {
	/** The stand-ins of one run. {@code redirects} is what the guard needs to know. */
	final class Running implements AutoCloseable {
		private final List<Child> children = new ArrayList<>();
		final List<String> redirects = new ArrayList<>();
		private int mysqlPort;

		/** Every table and column, to notice a version that changes them. */
		List<String> schema() throws IOException, InterruptedException {
			if (mysql == null) return List.of();
			return sql(mysqlPort, "select concat_ws(' ', table_schema, table_name, column_name, column_type, is_nullable) "
					+ "from information_schema.columns where table_schema in (" + quotedNames() + ") order by 1").lines().toList();
		}

		@Override
		public void close() throws IOException {
			for (Child child : children) child.close();
		}
	}

	private final Config.MySql mysql;
	private final Config.Redis redis;
	private final Path run;
	private final String rootPassword = HexFormat.of().formatHex(new java.security.SecureRandom().generateSeed(16));

	Databases(Config config, Path run) {
		this.mysql = config.mysql();
		this.redis = config.redis();
		this.run = run;
	}

	/** Bytes the original databases take. */
	static long size(Config config) throws IOException, InterruptedException {
		Config.MySql mysql = config.mysql();
		if (mysql == null) return 0;
		return Long.parseLong(run(client(mysql, mysql.mysql(), "-N", "-e",
				"select coalesce(sum(data_length + index_length), 0) from information_schema.tables where table_schema in (" + quotedNames(mysql) + ")"),
				mysql.password(), "MYSQL_PWD", null, "Could not connect to the real MySQL").strip());
	}

	static void dump(Config config, Path file) throws IOException, InterruptedException {
		if (config.mysql() != null) dump(config.mysql(), file);
	}

	private static void dump(Config.MySql mysql, Path file) throws IOException, InterruptedException {
		var command = client(mysql, mysql.mysqldump(), "--single-transaction", "--no-tablespaces", "--routines", "--triggers",
				"--set-gtid-purged=OFF", "--result-file=" + file, "--databases");
		command.addAll(mysql.databases());
		run(command, mysql.password(), "MYSQL_PWD", null, "Could not copy MySQL");
	}

	void copyOriginals() throws Exception {
		if (mysql != null) {
			Path dump = run.resolve("dump.sql");
			dump(mysql, dump);

			Path data = run.resolve("mysql-base");
			Files.createDirectories(data);
			run(List.of(mysql.mysqld(), "--no-defaults", "--initialize-insecure", "--datadir=" + data), null, null, null, "Could not create the temporary MySQL");
			var setup = new ArrayList<String>();
			setup.add("ALTER USER 'root'@'localhost' IDENTIFIED BY '" + rootPassword + "';");
			setup.add("CREATE USER '" + escape(mysql.user()) + "'@'%' IDENTIFIED BY '" + escape(mysql.password()) + "';");
			for (String name : mysql.databases()) setup.add("GRANT ALL ON `" + name + "`.* TO '" + escape(mysql.user()) + "'@'%';");
			Path setupFile = run.resolve("setup.sql");
			Files.write(setupFile, setup);
			int port = LeakCheck.freePort();
			try (Child child = startMySql(data, port, "--init-file=" + setupFile)) {
				run(root(port), rootPassword, "MYSQL_PWD", dump, "Could not load the data into the temporary MySQL");
				sql(port, "shutdown");
				if (!child.process.waitFor(60, TimeUnit.SECONDS)) throw new Stop("The temporary MySQL does not stop.");
			} finally {
				Files.delete(setupFile);
				Files.delete(dump);
			}
		}
		if (redis != null)
			run(List.of(redis.cli(), "-h", host(redis.address()), "-p", port(redis.address()), "--rdb", run.resolve("redis-base.rdb").toString()),
					redis.password(), "REDISCLI_AUTH", null, "Could not copy Redis");
	}

	/** Starts fresh stand-ins, as the originals were when they were copied. */
	Running start() throws Exception {
		var running = new Running();
		try {
			if (mysql != null) {
				Path data = Rehearsal.fresh(run.resolve("mysql"));
				Clone.copy(run.resolve("mysql-base"), data.resolve("data"), Set.of());
				running.mysqlPort = LeakCheck.freePort();
				running.children.add(startMySql(data.resolve("data"), running.mysqlPort));
				running.redirects.add(mysql.address() + "=" + running.mysqlPort);
			}
			if (redis != null) {
				Path data = Rehearsal.fresh(run.resolve("redis"));
				Files.copy(run.resolve("redis-base.rdb"), data.resolve("dump.rdb"));
				int port = LeakCheck.freePort();
				Path settings = data.resolve("redis.conf"); // a file, because a command line is visible to everyone
				Files.writeString(settings, "bind 127.0.0.1\nport " + port + "\ndir \"" + data.toString().replace("\\", "/") + "\"\nsave \"\"\nappendonly no\n"
						+ (redis.password().isEmpty() ? "" : "requirepass \"" + redis.password().replace("\\", "\\\\").replace("\"", "\\\"") + "\"\n"));
				var child = new Child(new ProcessBuilder(redis.server(), settings.toString()).redirectErrorStream(true)
						.redirectOutput(run.resolve("redis.log").toFile()), run.resolve("redis.pid"));
				running.children.add(child);
				waitFor(child, "Temporary Redis", run.resolve("redis.log"), () -> run(List.of(redis.cli(), "-p", "" + port, "ping"),
						redis.password(), "REDISCLI_AUTH", null, "").contains("PONG"));
				running.redirects.add(redis.address() + "=" + port);
			}
			return running;
		} catch (Exception e) {
			running.close();
			throw e;
		}
	}

	private Child startMySql(Path data, int port, String... more) throws Exception {
		Path log = run.resolve("mysql.log");
		var command = new ArrayList<>(List.of(mysql.mysqld(), "--no-defaults", "--datadir=" + data, "--port=" + port, "--bind-address=127.0.0.1",
				"--socket=rehearsal.sock", "--mysqlx=OFF", "--skip-log-bin", "--secure-file-priv=NULL"));
		command.addAll(List.of(more));
		var child = new Child(new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()), run.resolve("mysql.pid"));
		try {
			waitFor(child, "Temporary MySQL", log, () -> !sql(port, "select 1").isEmpty());
			return child;
		} catch (Exception e) {
			child.close();
			throw e;
		}
	}

	private interface Check { boolean ok() throws Exception; }

	private static void waitFor(Child child, String name, Path log, Check check) throws Exception {
		for (int attempt = 0; attempt < 120; attempt++) {
			if (!child.process.isAlive()) break;
			try {
				if (check.ok()) return;
			} catch (Stop e) {
				// Not listening yet.
			}
			Thread.sleep(500);
		}
		var lines = Files.readAllLines(log);
		throw new Stop(name + " did not start.\n" + String.join("\n", lines.subList(Math.max(0, lines.size() - 5), lines.size())));
	}

	private String sql(int port, String statement) throws IOException, InterruptedException {
		var command = root(port);
		command.addAll(List.of("-N", "-e", statement));
		return run(command, rootPassword, "MYSQL_PWD", null, "A command of the temporary MySQL failed");
	}

	private List<String> root(int port) {
		return new ArrayList<>(List.of(mysql.mysql(), "--no-defaults", "--protocol=TCP", "-h127.0.0.1", "-P" + port, "-uroot"));
	}

	private static List<String> client(Config.MySql mysql, String program, String... more) {
		var command = new ArrayList<>(List.of(program, "--no-defaults", "--protocol=TCP", "-h" + host(mysql.address()), "-P" + port(mysql.address()), "-u" + mysql.user()));
		command.addAll(List.of(more));
		return command;
	}

	/** Runs a tool to its end. The password travels in the environment, never on the command line. */
	private static String run(List<String> command, String password, String variable, Path input, String failure) throws IOException, InterruptedException {
		Path output = Files.createTempFile("rehearsal", ".out");
		Path errors = Files.createTempFile("rehearsal", ".err");
		try {
			var builder = new ProcessBuilder(command).redirectOutput(output.toFile()).redirectError(errors.toFile());
			if (password != null && !password.isEmpty()) builder.environment().put(variable, password);
			if (input != null) builder.redirectInput(input.toFile());
			int exit = builder.start().waitFor();
			String error = Files.readString(errors).strip();
			// redis-cli reports a refused login on stdout and still exits with 0.
			if (exit != 0 || error.contains("NOAUTH") || error.contains("WRONGPASS")) throw new Stop(failure + ": " + error);
			return Files.readString(output);
		} finally {
			Files.delete(output);
			Files.delete(errors);
		}
	}

	private String quotedNames() { return quotedNames(mysql); }

	private static String quotedNames(Config.MySql mysql) {
		return mysql.databases().stream().map(name -> "'" + name + "'").collect(Collectors.joining(","));
	}

	private static String escape(String text) { return text.replace("\\", "\\\\").replace("'", "\\'"); }

	private static String host(String address) { return address.substring(0, address.lastIndexOf(':')); }

	private static String port(String address) { return address.substring(address.lastIndexOf(':') + 1); }
}

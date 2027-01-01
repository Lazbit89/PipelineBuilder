package org.lazberry.rehearsal.app;

/**
 * How to reach the server's computer.
 * @param name what the user calls it, may be empty
 * @param ssh user@host or user@host:port
 * @param folder on that computer, holds all we put there
 * @param key the file of the SSH key to use; empty for the ones ssh finds itself
 */
record Settings(String name, String ssh, String folder, String key) {
	Settings {
		name = name == null ? "" : name.strip();
		if (name.length() > 60) throw new IllegalArgumentException("Enter a name of up to 60 characters.");
		key = key == null ? "" : key.strip().replace("\"", ""); // Windows copies paths with quotes
		if (key.length() > 500 || key.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("There is no such key file: " + key);
		// Both end up on a command line.
		if (ssh == null || !ssh.matches("[A-Za-z0-9_][A-Za-z0-9_.@-]*(:\\d{1,5})?")) throw new IllegalArgumentException("Enter the address as user@address, for example me@192.168.0.10");
		if (folder == null || !folder.matches("[A-Za-z0-9_/][A-Za-z0-9_./-]*")) throw new IllegalArgumentException("The folder has characters that cannot be used: " + folder);
	}

	Settings(String ssh, String folder) { this("", ssh, folder, ""); }

	String target() { return ssh.replaceFirst(":\\d+$", ""); }

	/** Empty when the address does not say. */
	String port() { return ssh.contains(":") ? ssh.substring(ssh.lastIndexOf(':') + 1) : ""; }

	/** As the user would type it. */
	String command() { return "ssh " + (key.isEmpty() ? "" : "-i \"" + key + "\" ") + (port().isEmpty() ? "" : "-p " + port() + " ") + target(); }
}

package org.lazberry.rehearsal.tools;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

/** Vault's economy, reached by name so that nothing here needs Vault to be built or loaded. Main thread. */
final class Money {
	/** @return null when the server has no economy */
	static Double of(OfflinePlayer player) throws ReflectiveOperationException {
		for (Class<?> service : Bukkit.getServicesManager().getKnownServices())
			if (service.getName().equals("net.milkbowl.vault.economy.Economy"))
				return (Double) service.getMethod("getBalance", OfflinePlayer.class).invoke(Bukkit.getServicesManager().load(service), player);
		return null;
	}

	static void set(OfflinePlayer player, double to) throws ReflectiveOperationException {
		Double now = of(player);
		if (now == null) throw new IllegalStateException("The server has no money plugin (Vault).");
		if (now == to) return;
		for (Class<?> service : Bukkit.getServicesManager().getKnownServices()) {
			if (!service.getName().equals("net.milkbowl.vault.economy.Economy")) continue;
			Object answer = service.getMethod(now < to ? "depositPlayer" : "withdrawPlayer", OfflinePlayer.class, double.class)
					.invoke(Bukkit.getServicesManager().load(service), player, Math.abs(to - now));
			if (!(boolean) answer.getClass().getMethod("transactionSuccess").invoke(answer)) throw new IllegalStateException("The money plugin refused.");
		}
	}

	private Money() {}
}

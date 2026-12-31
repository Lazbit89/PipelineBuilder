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
		if (now == null) throw new IllegalStateException("서버에 돈 플러그인(Vault)이 없습니다.");
		if (now == to) return;
		for (Class<?> service : Bukkit.getServicesManager().getKnownServices()) {
			if (!service.getName().equals("net.milkbowl.vault.economy.Economy")) continue;
			Object answer = service.getMethod(now < to ? "depositPlayer" : "withdrawPlayer", OfflinePlayer.class, double.class)
					.invoke(Bukkit.getServicesManager().load(service), player, Math.abs(to - now));
			if (!(boolean) answer.getClass().getMethod("transactionSuccess").invoke(answer)) throw new IllegalStateException("돈 플러그인이 거절했습니다.");
		}
	}

	private Money() {}
}

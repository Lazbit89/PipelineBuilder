package org.lazberry.rehearsal.tools;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Times as admins read and type them, in the server's time zone. */
final class When {
	static final ZoneId ZONE = ZoneId.systemDefault();
	private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZONE);

	static String show(long millis) { return SHOWN.format(Instant.ofEpochMilli(millis)); }

	/**
	 * The last millisecond of what was typed: "12-24" is that whole day, "16" (or "16시") that hour, "16:30" that minute.
	 * Without a year it is the last such day that is not in the future.
	 * @param time may be null
	 * @throws IllegalArgumentException when it is not a date or time
	 */
	static long until(String date, String time, LocalDate today) {
		try {
			String[] d = date.split("[-./]");
			if (d.length != 2 && d.length != 3) throw new IllegalArgumentException(date);
			LocalDate on = LocalDate.of(d.length == 3 ? Integer.parseInt(d[0]) : today.getYear(), Integer.parseInt(d[d.length - 2]), Integer.parseInt(d[d.length - 1]));
			if (d.length == 2 && on.isAfter(today)) on = on.minusYears(1);
			var end = on.plusDays(1).atStartOfDay();
			if (time != null) {
				String[] t = time.replace("시", "").split(":");
				if (t.length > 2) throw new IllegalArgumentException(time);
				var from = on.atTime(Integer.parseInt(t[0]), t.length == 2 ? Integer.parseInt(t[1]) : 0);
				end = t.length == 2 ? from.plusMinutes(1) : from.plusHours(1);
			}
			return end.atZone(ZONE).toInstant().toEpochMilli() - 1;
		} catch (DateTimeException e) {
			throw new IllegalArgumentException(e);
		}
	}

	private When() {}
}

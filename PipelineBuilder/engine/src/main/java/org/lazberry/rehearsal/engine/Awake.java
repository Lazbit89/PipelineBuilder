package org.lazberry.rehearsal.engine;

/**
 * Keeps the processor from saving power while a version is measured. An idle computer was seen to take five times as
 * long for the same tick as one with something else to do, so the numbers told how busy it was, not how good the plugin is.
 */
final class Awake implements AutoCloseable {
	private volatile boolean done;

	Awake() {
		// shortcut: with fewer cores this would take time from the server itself; there the numbers stay less steady.
		if (Runtime.getRuntime().availableProcessors() < 4) return;
		Thread.ofPlatform().daemon().name("awake").start(() -> {
			while (!done) Thread.onSpinWait();
		});
	}

	@Override
	public void close() { done = true; }
}

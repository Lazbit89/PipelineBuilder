package org.lazberry.rehearsal.engine;

/** The rehearsal cannot go on, for a reason the user can act on. */
public final class Stop extends RuntimeException {
	public Stop(String message) { super(message); }
}

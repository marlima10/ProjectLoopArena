package br.com.discstrike.engine.match;

public enum EndReason {
    ROUNDS_WON,
    /** The same attempt failed to settle twice in a row; the match has no winner. */
    PHYSICS_FAILURE
}

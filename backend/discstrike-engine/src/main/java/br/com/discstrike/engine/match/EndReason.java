package br.com.discstrike.engine.match;

public enum EndReason {
    ROUNDS_WON,
    /** The same attempt failed to settle twice in a row; the match has no winner. */
    PHYSICS_FAILURE,
    /** A team gave up; the other one wins. */
    RESIGNED,
    /** A team did not come back in time. Without a winner, neither did. */
    DISCONNECTED
}

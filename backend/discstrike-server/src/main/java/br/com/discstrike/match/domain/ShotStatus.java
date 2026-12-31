package br.com.discstrike.match.domain;

public enum ShotStatus {
    /** Accepted for good and waiting for its simulation to be settled. */
    ACCEPTED,
    SETTLED,
    /** Undone because the discs did not settle; the attempt was given back. */
    VOIDED,
    FAILED_RECOVERY
}

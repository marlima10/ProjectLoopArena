package br.com.discstrike.match.application;

import java.util.UUID;

/** The match changed after it was read, so nothing was stored. */
public class StaleMatchStateException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public StaleMatchStateException(UUID matchId, long expectedVersion) {
        super("Match " + matchId + " is no longer in version " + expectedVersion);
    }
}

package br.com.discstrike.match.application;

import java.util.UUID;

/** Simulating the shot again would fail or give another result, so trying later does not help. */
class UnrecoverableShotException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    UnrecoverableShotException(UUID matchId, String reason) {
        super("Match " + matchId + " cannot be simulated: " + reason);
    }

    UnrecoverableShotException(UUID matchId, Throwable cause) {
        super("Match " + matchId + " cannot be simulated", cause);
    }
}

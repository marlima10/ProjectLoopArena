package br.com.discstrike.match.application;

import java.util.UUID;

/** The stored match cannot be used by this version of the server. Nothing was changed; it needs to be recovered. */
public class UnreadableMatchException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final UUID matchId;

    public UnreadableMatchException(UUID matchId, String reason) {
        super("Match " + matchId + " cannot be read: " + reason);
        this.matchId = matchId;
    }

    public UnreadableMatchException(UUID matchId, Throwable cause) {
        super("Match " + matchId + " cannot be read", cause);
        this.matchId = matchId;
    }

    public UUID matchId() {
        return matchId;
    }
}

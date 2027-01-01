package br.com.discstrike.match.application;

import java.util.UUID;

/** Events after the requested one are no longer stored, so only the snapshot tells the current state. */
public class EventHistoryExpiredException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public EventHistoryExpiredException(UUID matchId, long afterSeq) {
        super("Match " + matchId + " no longer has every event after " + afterSeq);
    }
}

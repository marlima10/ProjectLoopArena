package br.com.discstrike.match.application;

import java.util.UUID;

public class MatchNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MatchNotFoundException(UUID matchId) {
        super("Match not found: " + matchId);
    }
}

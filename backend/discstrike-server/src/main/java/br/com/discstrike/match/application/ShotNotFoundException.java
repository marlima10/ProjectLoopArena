package br.com.discstrike.match.application;

import java.util.UUID;

/** Also when the shot belongs to another match. */
public class ShotNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ShotNotFoundException(UUID matchId, UUID shotId) {
        super("Match " + matchId + " has no shot " + shotId);
    }
}

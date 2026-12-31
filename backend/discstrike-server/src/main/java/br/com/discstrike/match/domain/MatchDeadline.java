package br.com.discstrike.match.domain;

import br.com.discstrike.engine.match.MatchPhase;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Deadline of one exact state of a match. It is worth nothing after the match changes. */
public record MatchDeadline(UUID matchId, MatchPhase phase, long stateVersion, Instant at) {

    public MatchDeadline {
        Objects.requireNonNull(matchId, "matchId");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(at, "at");
    }
}

package br.com.discstrike.match.domain;

import br.com.discstrike.engine.model.Team;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Launch just accepted.
 *
 * @param attempt number of this attempt of the team in the round, from 1
 * @param acceptedStateVersion version of the match created by this shot
 */
public record Shot(
        UUID id, UUID matchId, int roundNumber, UUID playerId, Team team, int attempt, LaunchRequest request,
        long acceptedStateVersion, Instant acceptedAt) {

    public Shot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(matchId, "matchId");
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(team, "team");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(acceptedAt, "acceptedAt");
    }
}

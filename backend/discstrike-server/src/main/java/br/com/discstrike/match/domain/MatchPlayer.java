package br.com.discstrike.match.domain;

import br.com.discstrike.engine.model.Team;
import java.util.Objects;
import java.util.UUID;

public record MatchPlayer(UUID playerId, Team team) {

    public MatchPlayer {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(team, "team");
    }
}

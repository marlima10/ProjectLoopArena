package br.com.discstrike.match.domain;

import br.com.discstrike.engine.model.Team;
import java.util.Objects;
import java.util.UUID;

/**
 * Attempt lost because the launch clock ran out, to be stored with the match that follows it.
 *
 * @param shotId identifies the attempt among the shots, although no disc was launched
 * @param attempt number of this attempt of the team in the round, from 1
 */
public record ExpiredTurn(UUID shotId, int roundNumber, Team team, int attempt, MatchTransition transition) {

    public ExpiredTurn {
        Objects.requireNonNull(shotId, "shotId");
        Objects.requireNonNull(team, "team");
        Objects.requireNonNull(transition, "transition");
    }
}

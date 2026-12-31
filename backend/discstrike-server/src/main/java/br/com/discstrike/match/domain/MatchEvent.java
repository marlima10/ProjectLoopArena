package br.com.discstrike.match.domain;

import br.com.discstrike.engine.match.EndReason;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Durable events of docs/WEBSOCKET.md. */
public sealed interface MatchEvent {

    record MatchStarted(Match initial) implements MatchEvent {}

    record RoundStarted(int number, Side redSide, Team starterTeam) implements MatchEvent {}

    record TurnStarted(Team team, UUID playerId, Instant deadlineAt, int shotLimitPerTeam) implements MatchEvent {}

    record ShotStarted(UUID shotId, Team team, int attempt) implements MatchEvent {}

    record ShotSettled(UUID shotId, ShotResult result) implements MatchEvent {}

    /** @param discs table restored to what it was before the launch */
    record ShotVoided(UUID shotId, Team team, int attempt, List<DiscState> discs) implements MatchEvent {}

    /** The attempt was lost without a launch. */
    record TurnExpired(Team team, int attempt) implements MatchEvent {}

    /** @param extraPair number of the extra pair in the round, from 1 */
    record TieBreakStarted(int extraPair, int shotLimitPerTeam, Team starterTeam) implements MatchEvent {}

    /** @param intervalEndsAt empty when the match ends with the round */
    record RoundFinished(Team winnerTeam, TeamTally score, TeamTally roundWins, Optional<Instant> intervalEndsAt)
            implements MatchEvent {}

    /**
     * @param roundNumber round that ended before the interval
     * @param readyTeams every team that is ready, not only the latest one
     */
    record RoundReadyChanged(int roundNumber, Set<Team> readyTeams) implements MatchEvent {

        public RoundReadyChanged {
            readyTeams = Set.copyOf(readyTeams);
        }
    }

    /** @param winnerTeam empty when nobody won */
    record MatchFinished(Optional<Team> winnerTeam, EndReason endReason, TeamTally roundWins) implements MatchEvent {}
}

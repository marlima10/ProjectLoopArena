package br.com.discstrike.engine.match;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable, self-contained match state: enough to resume the match, including a shot being simulated.
 *
 * @param readyTeams teams that asked to shorten the current interval
 * @param winner match winner; empty while playing or when the match ended without one
 * @param endReason present only when the match is over
 */
public record MatchState(
        MatchPhase phase,
        RoundState round,
        TeamTally roundWins,
        Set<Team> readyTeams,
        Optional<Team> winner,
        Optional<EndReason> endReason) {

    public MatchState {
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(round, "round");
        Objects.requireNonNull(roundWins, "roundWins");
        readyTeams = Set.copyOf(readyTeams);
        Objects.requireNonNull(winner, "winner");
        Objects.requireNonNull(endReason, "endReason");
        if ((phase == MatchPhase.SIMULATING) != round.launchedDisc().isPresent()) {
            throw new IllegalArgumentException("A launched disc exists only while simulating");
        }
    }

    static MatchState playing(MatchPhase phase, RoundState round, TeamTally roundWins) {
        return new MatchState(phase, round, roundWins, Set.of(), Optional.empty(), Optional.empty());
    }
}

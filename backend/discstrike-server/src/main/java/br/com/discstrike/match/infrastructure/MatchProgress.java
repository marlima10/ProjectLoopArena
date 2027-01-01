package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.match.EndReason;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.domain.Match;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Short state of a match, given to who changes it without a launch. The table is in {@link MatchSnapshot}.
 *
 * @param roundReady null outside the interval
 * @param deadlineAt null when nobody has to act
 * @param winnerTeam null while playing or when nobody won
 * @param endReason null while playing
 */
record MatchProgress(
        UUID matchId, long stateVersion, long lastEventSeq, MatchPhase phase, int roundNumber, Ready roundReady,
        Instant serverTime, Instant deadlineAt, Team winnerTeam, EndReason endReason) {

    record Ready(@JsonProperty("RED") boolean red, @JsonProperty("BLUE") boolean blue) {

        static Ready of(Set<Team> teams) {
            return new Ready(teams.contains(Team.RED), teams.contains(Team.BLUE));
        }
    }

    static MatchProgress of(Match match, Instant serverTime) {
        MatchState state = match.state();
        Ready ready = state.phase() == MatchPhase.ROUND_INTERVAL ? Ready.of(state.readyTeams()) : null;
        return new MatchProgress(match.id(), match.stateVersion(), match.lastEventSeq(), state.phase(),
                state.round().number(), ready, serverTime, match.deadlineAt().orElse(null),
                state.winner().orElse(null), state.endReason().orElse(null));
    }
}

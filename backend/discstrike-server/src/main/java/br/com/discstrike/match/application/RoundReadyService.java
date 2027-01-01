package br.com.discstrike.match.application;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchRefusal;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Service;

/** Lets both players shorten the interval between rounds (ADR 015). */
@Service
public class RoundReadyService {

    private final MatchCoordinator coordinator;
    private final MatchRepository matches;
    private final AttendanceRepository attendances;
    private final MatchRules rules;
    private final Clock clock;

    public RoundReadyService(
            MatchCoordinator coordinator, MatchRepository matches, AttendanceRepository attendances, MatchRules rules,
            Clock clock) {
        this.coordinator = coordinator;
        this.matches = matches;
        this.attendances = attendances;
        this.rules = rules;
        this.clock = clock;
    }

    /**
     * Repeating a request that was accepted changes nothing, even after the next round started. A match already
     * decided by an absence takes no new readiness, even if it has not been ended yet.
     *
     * @param roundNumber round that ended
     * @return the current match
     * @throws MatchNotFoundException also when the player is not in the match, so that its existence is not revealed
     * @throws br.com.discstrike.match.domain.MatchRefusedException if the interval of that round is not open
     */
    public Match ready(UUID matchId, UUID playerId, int roundNumber) {
        AtomicReference<Match> unchanged = new AtomicReference<>();
        return coordinator.coordinate(matchId, match -> {
            Team team = match.teamOf(playerId).orElseThrow(() -> new MatchNotFoundException(matchId));
            if (matches.wasReady(matchId, roundNumber, team)) {
                unchanged.set(match);
                return Optional.empty();
            }
            Instant now = clock.instant();
            MatchTransition ready = match.markReady(team, roundNumber, rules, now);
            if (attendances.find(matchId).departure(now).isPresent()) {
                throw match.refused(MatchRefusal.MATCH_NOT_IN_INTERVAL);
            }
            return Optional.of(ready);
        }).map(MatchTransition::match).orElseGet(unchanged::get);
    }
}

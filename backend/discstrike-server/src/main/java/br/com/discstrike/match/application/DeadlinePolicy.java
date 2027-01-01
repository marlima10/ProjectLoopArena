package br.com.discstrike.match.application;

import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.domain.Departure;
import br.com.discstrike.match.domain.ExpiredTurn;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * A turn that runs out loses its attempt; an interval that runs out starts the next round. Between a deadline and an
 * absence that are both over, the earlier one is applied first, and the absence if they are simultaneous (ADR 024).
 * Only the official instants count, so the result does not depend on which search finds the match first.
 */
@Service
public class DeadlinePolicy implements DeadlineExpiration {

    private final ShotRepository shots;
    private final AttendanceRepository attendances;
    private final MatchRules rules;

    public DeadlinePolicy(ShotRepository shots, AttendanceRepository attendances, MatchRules rules) {
        this.shots = shots;
        this.attendances = attendances;
        this.rules = rules;
    }

    @Override
    public MatchTransition expire(Match match, Instant now) {
        return attendances.find(match.id()).departure(now)
                .map(departure -> depart(match, departure, now))
                .orElseGet(() -> applyDeadline(match, now));
    }

    /**
     * Ends the match, unless its deadline was over before the absence was decided. Then only the deadline is applied:
     * if the match goes on, the absence has to be evaluated again. A resignation is never delayed.
     */
    MatchTransition depart(Match match, Departure departure, Instant now) {
        boolean deadlineFirst =
                departure instanceof Departure.Absence && match.hasDeadlineBefore(departure.at());
        return deadlineFirst ? applyDeadline(match, now) : match.end(departure, rules, now);
    }

    private MatchTransition applyDeadline(Match match, Instant now) {
        return switch (match.state().phase()) {
            case AIMING -> {
                ExpiredTurn expired = match.expireTurn(UUID.randomUUID(), rules, now);
                shots.expire(expired);
                yield expired.transition();
            }
            case ROUND_INTERVAL -> match.startNextRound(rules, now);
            case SIMULATING, FINISHED, ABANDONED ->
                    throw new IllegalStateException("Phase " + match.state().phase() + " has no deadline");
        };
    }
}

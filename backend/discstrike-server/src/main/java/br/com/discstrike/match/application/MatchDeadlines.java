package br.com.discstrike.match.application;

import br.com.discstrike.match.domain.MatchDeadline;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Executor;

/** Takes the deadlines that are over to the coordinator. */
public final class MatchDeadlines {

    static final int BATCH_SIZE = DueMatches.BATCH_SIZE;

    private final MatchCoordinator coordinator;
    private final DeadlineExpiration expiration;
    private final Clock clock;
    private final DueMatches<MatchDeadline> due;

    public MatchDeadlines(
            MatchRepository matches, MatchCoordinator coordinator, DeadlineExpiration expiration, Clock clock,
            Executor executor) {
        this.coordinator = coordinator;
        this.expiration = expiration;
        this.clock = clock;
        this.due = new DueMatches<>((after, limit) -> matches.findDue(clock.instant(), after, limit),
                MatchDeadline::matchId, this::expire, executor);
    }

    /** Sends one batch of due matches to the executor, without waiting. */
    public void dispatchDue() {
        due.dispatch();
    }

    /** Applies the deadline only if the match is still in the same phase and version. Repeating it is harmless. */
    public Optional<MatchTransition> expire(MatchDeadline deadline) {
        return coordinator.coordinate(deadline.matchId(), match -> {
            Instant now = clock.instant();
            return match.isExpired(deadline, now) ? Optional.of(expiration.expire(match, now)) : Optional.empty();
        });
    }
}

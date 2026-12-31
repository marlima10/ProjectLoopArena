package br.com.discstrike.match.application;

import br.com.discstrike.match.domain.MatchDeadline;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Takes the deadlines that are over to the coordinator. The database is the only source of deadlines, so they
 * survive a restart, and a signal that fails is found again by the next search.
 */
public class MatchDeadlines {

    static final int BATCH_SIZE = 100;

    private static final Logger LOG = LoggerFactory.getLogger(MatchDeadlines.class);

    private final MatchRepository matches;
    private final MatchCoordinator coordinator;
    private final DeadlineExpiration expiration;
    private final Clock clock;
    private final Executor executor;
    private final Set<UUID> inProgress = ConcurrentHashMap.newKeySet();
    /** Where the next search continues; empty to start again from the oldest deadline. */
    private Optional<MatchDeadline> lastSearched = Optional.empty();

    public MatchDeadlines(
            MatchRepository matches, MatchCoordinator coordinator, DeadlineExpiration expiration, Clock clock,
            Executor executor) {
        this.matches = matches;
        this.coordinator = coordinator;
        this.expiration = expiration;
        this.clock = clock;
        this.executor = executor;
    }

    /**
     * Sends one batch of due matches to the executor, without waiting; a match still being handled is not sent
     * again. Each call continues from the previous one, so matches that are stuck or failing do not hide the others.
     */
    public synchronized void dispatchDue() {
        List<MatchDeadline> due = matches.findDue(clock.instant(), lastSearched, BATCH_SIZE);
        lastSearched = due.size() < BATCH_SIZE ? Optional.empty() : Optional.of(due.getLast());
        due.forEach(this::dispatch);
    }

    /** Applies the deadline only if the match is still in the same phase and version. Repeating it is harmless. */
    public Optional<MatchTransition> expire(MatchDeadline deadline) {
        return coordinator.coordinate(deadline.matchId(), match -> {
            Instant now = clock.instant();
            return match.isExpired(deadline, now) ? Optional.of(expiration.expire(match, now)) : Optional.empty();
        });
    }

    private void dispatch(MatchDeadline deadline) {
        if (!inProgress.add(deadline.matchId())) {
            return;
        }
        try {
            executor.execute(() -> handle(deadline));
        } catch (RejectedExecutionException exception) {
            inProgress.remove(deadline.matchId());
            LOG.warn("No capacity to expire match {}; it will be tried again", deadline.matchId());
        }
    }

    private void handle(MatchDeadline deadline) {
        try {
            expire(deadline);
        } catch (RuntimeException exception) {
            LOG.error("Could not expire match {} in version {}; it will be tried again",
                    deadline.matchId(), deadline.stateVersion(), exception);
        } finally {
            inProgress.remove(deadline.matchId());
        }
    }
}

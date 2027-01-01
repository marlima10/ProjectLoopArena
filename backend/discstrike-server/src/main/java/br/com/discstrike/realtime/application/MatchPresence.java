package br.com.discstrike.realtime.application;

import br.com.discstrike.match.application.AttendanceService;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Turns the subscriptions of a player to a match into absences and returns. Only the first subscription and the loss
 * of the last one are reported, whatever the connection (tab, device) they belong to.
 *
 * <p>The report happens while the player's turn is held, so {@link AttendanceService} receives the changes in the
 * order in which they happened.
 */
@Component
class MatchPresence {

    static final Duration RETRY_DELAY = Duration.ofSeconds(5);
    private static final int MAX_ATTEMPTS = 12;
    private static final Logger LOG = LoggerFactory.getLogger(MatchPresence.class);

    record Subscription(String connectionId, String subscriptionId) {}

    private record Participant(UUID matchId, UUID playerId) {}

    private final AttendanceService attendance;
    private final TaskScheduler scheduler;
    private final Clock clock;
    /** Participants with at least one subscription. Each entry changes only under the lock of its participant. */
    private final Map<Participant, Set<Subscription>> present = new ConcurrentHashMap<>();
    /** Fixed set of locks, shared by hash: nothing to clean up, and never more than one is held at a time. */
    private final Object[] locks = IntStream.range(0, 64).mapToObj(_ -> new Object()).toArray();
    private volatile boolean stopping;

    MatchPresence(AttendanceService attendance, @Qualifier("taskScheduler") TaskScheduler scheduler, Clock clock) {
        this.attendance = attendance;
        this.scheduler = scheduler;
        this.clock = clock;
    }

    /** If the return cannot be stored, the exception reaches the caller and the subscription does not count. */
    void arrived(UUID matchId, UUID playerId, Subscription subscription) {
        Participant participant = new Participant(matchId, playerId);
        synchronized (lockOf(participant)) {
            Set<Subscription> subscriptions = present.get(participant);
            if (subscriptions == null) {
                attendance.reconnected(matchId, playerId);
                subscriptions = new HashSet<>();
                present.put(participant, subscriptions);
            }
            subscriptions.add(subscription);
        }
    }

    /** Never fails: an absence that cannot be stored now is tried again later. */
    void left(UUID matchId, UUID playerId, Subscription subscription) {
        Participant participant = new Participant(matchId, playerId);
        synchronized (lockOf(participant)) {
            Set<Subscription> subscriptions = present.get(participant);
            if (subscriptions != null && subscriptions.remove(subscription) && subscriptions.isEmpty()) {
                present.remove(participant);
                reportAbsence(participant, 1);
            }
        }
    }

    /** From here on the server is closing the connections: the players did not leave. */
    @EventListener(ContextClosedEvent.class)
    void stopReporting() {
        stopping = true;
    }

    private void reportAbsence(Participant participant, int attempt) {
        if (stopping) {
            return;
        }
        try {
            attendance.disconnected(participant.matchId(), participant.playerId());
        } catch (RuntimeException exception) {
            if (attempt == MAX_ATTEMPTS) {
                LOG.error("The absence of a player in match {} was not stored", participant.matchId(), exception);
                return;
            }
            LOG.warn("The absence of a player in match {} will be stored later", participant.matchId(), exception);
            scheduler.schedule(() -> retry(participant, attempt + 1), clock.instant().plus(RETRY_DELAY));
        }
    }

    private void retry(Participant participant, int attempt) {
        synchronized (lockOf(participant)) {
            if (!present.containsKey(participant)) {
                reportAbsence(participant, attempt);
            }
        }
    }

    private Object lockOf(Participant participant) {
        return locks[Math.floorMod(participant.hashCode(), locks.length)];
    }
}

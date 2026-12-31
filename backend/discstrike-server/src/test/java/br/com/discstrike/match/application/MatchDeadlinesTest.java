package br.com.discstrike.match.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchDeadline;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

class MatchDeadlinesTest {

    private static final Instant START = Instant.parse("2026-12-31T12:00:00Z");
    private static final Instant DEADLINE = START.plusSeconds(45);
    private static final UUID ONE = new UUID(0, 1);
    private static final UUID TWO = new UUID(0, 2);

    private final InMemoryMatches matches = new InMemoryMatches();
    private final Queue<Runnable> submitted = new ArrayDeque<>();

    @BeforeEach
    void startAMatch() {
        matches.stored.put(ONE, MatchFixture.started(ONE, START));
    }

    @Test
    void nothingIsSentBeforeTheDeadline() {
        MatchDeadlines deadlines = deadlinesAt(DEADLINE.minusNanos(1_000), submitted::add);

        deadlines.dispatchDue();

        assertThat(submitted).isEmpty();
        assertThat(deadlines.expire(deadlineOf(ONE))).isEmpty();
        assertThat(versionOf(ONE)).isZero();
    }

    @Test
    void theDeadlineExpiresAtItsExactInstant() {
        deadlinesAt(DEADLINE, Runnable::run).dispatchDue();

        assertThat(versionOf(ONE)).isEqualTo(1);
        assertThat(deadlineOf(ONE).at()).isEqualTo(DEADLINE.plusSeconds(45));
    }

    @Test
    void aRepeatedSignalChangesTheMatchOnce() {
        MatchDeadline deadline = deadlineOf(ONE);
        // Late enough for the next deadline to be over too: only the version tells the signals apart.
        MatchDeadlines deadlines = deadlinesAt(DEADLINE.plusSeconds(600), Runnable::run);

        assertThat(deadlines.expire(deadline)).isPresent();
        assertThat(deadlines.expire(deadline)).isEmpty();

        assertThat(versionOf(ONE)).isEqualTo(1);
    }

    @Test
    void aSignalOvertakenByAMoveHasNoEffect() {
        MatchDeadlines deadlines = deadlinesAt(DEADLINE, submitted::add);
        deadlines.dispatchDue();
        matches.save(MatchFixture.nextTurn(matches.stored.get(ONE), DEADLINE.minusSeconds(1)));

        submitted.remove().run();

        assertThat(versionOf(ONE)).isEqualTo(1);
    }

    @Test
    void aMatchStillBeingHandledIsNotSentAgain() {
        MatchDeadlines deadlines = deadlinesAt(DEADLINE, submitted::add);

        deadlines.dispatchDue();
        deadlines.dispatchDue();

        assertThat(submitted).hasSize(1);
        submitted.remove().run();
        assertThat(versionOf(ONE)).isEqualTo(1);
    }

    @Test
    void aFailureDoesNotStopTheOthersAndIsTriedAgain() {
        matches.stored.put(TWO, MatchFixture.started(TWO, START));
        matches.failing.add(ONE);
        MatchDeadlines deadlines = deadlinesAt(DEADLINE, Runnable::run);

        deadlines.dispatchDue();

        assertThat(versionOf(ONE)).isZero();
        assertThat(versionOf(TWO)).isEqualTo(1);

        matches.failing.clear();
        deadlines.dispatchDue();

        assertThat(versionOf(ONE)).isEqualTo(1);
    }

    @Test
    void aFullExecutorLeavesTheMatchForTheNextSearch() {
        boolean[] full = {true};
        MatchDeadlines deadlines = deadlinesAt(DEADLINE, task -> {
            if (full[0]) {
                throw new RejectedExecutionException("full");
            }
            task.run();
        });

        deadlines.dispatchDue();
        assertThat(versionOf(ONE)).isZero();

        full[0] = false;
        deadlines.dispatchDue();
        assertThat(versionOf(ONE)).isEqualTo(1);
    }

    @Test
    void aFailingBatchDoesNotHideTheMatchesAfterIt() {
        List<UUID> failing = startMatches(1, MatchDeadlines.BATCH_SIZE);
        List<UUID> healthy = startMatches(MatchDeadlines.BATCH_SIZE + 1, 5);
        matches.failing.addAll(failing);
        int[] sent = new int[1];
        MatchDeadlines deadlines = deadlinesAt(DEADLINE, task -> {
            sent[0]++;
            task.run();
        });

        deadlines.dispatchDue();
        assertThat(sent[0]).isEqualTo(MatchDeadlines.BATCH_SIZE);
        assertThat(healthy).allMatch(match -> versionOf(match) == 0);

        deadlines.dispatchDue();
        assertThat(sent[0]).isEqualTo(MatchDeadlines.BATCH_SIZE + 5);
        assertThat(healthy).allMatch(match -> versionOf(match) == 1);

        matches.failing.clear();
        deadlines.dispatchDue();
        assertThat(failing).allMatch(match -> versionOf(match) == 1);
        assertThat(healthy).allMatch(match -> versionOf(match) == 1);
    }

    @Test
    void aBatchStillInProgressDoesNotHideTheMatchesAfterIt() {
        List<UUID> stuck = startMatches(1, MatchDeadlines.BATCH_SIZE);
        List<UUID> healthy = startMatches(MatchDeadlines.BATCH_SIZE + 1, 5);
        MatchDeadlines deadlines = deadlinesAt(DEADLINE, task -> {
            if (submitted.size() < MatchDeadlines.BATCH_SIZE) {
                submitted.add(task);
            } else {
                task.run();
            }
        });

        deadlines.dispatchDue();
        deadlines.dispatchDue();

        assertThat(submitted).hasSize(MatchDeadlines.BATCH_SIZE);
        assertThat(stuck).allMatch(match -> versionOf(match) == 0);
        assertThat(healthy).allMatch(match -> versionOf(match) == 1);
    }

    /** All with the same deadline, so only the id orders them. */
    private List<UUID> startMatches(int firstId, int count) {
        List<UUID> ids = IntStream.range(firstId, firstId + count).mapToObj(id -> new UUID(0, id)).toList();
        ids.forEach(id -> matches.stored.put(id, MatchFixture.started(id, START)));
        return ids;
    }

    private MatchDeadlines deadlinesAt(Instant now, Executor executor) {
        return new MatchDeadlines(matches,
                new MatchCoordinator(matches, mock(RoomService.class), TransactionOperations.withoutTransaction()),
                MatchFixture::nextTurn, Clock.fixed(now, ZoneOffset.UTC), executor);
    }

    private MatchDeadline deadlineOf(UUID match) {
        return matches.stored.get(match).deadline().orElseThrow();
    }

    private long versionOf(UUID match) {
        return matches.stored.get(match).stateVersion();
    }

    private static final class InMemoryMatches implements MatchRepository {

        private static final Comparator<MatchDeadline> ORDER =
                Comparator.comparing(MatchDeadline::at).thenComparing(MatchDeadline::matchId);

        private final Map<UUID, Match> stored = new LinkedHashMap<>();
        private final Set<UUID> failing = new HashSet<>();

        @Override
        public void create(MatchTransition started) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Match> findById(UUID id) {
            if (failing.contains(id)) {
                throw new IllegalStateException("Simulated failure");
            }
            return Optional.ofNullable(stored.get(id));
        }

        @Override
        public List<MatchDeadline> findDue(Instant now, Optional<MatchDeadline> after, int limit) {
            return stored.values().stream()
                    .flatMap(match -> match.deadline().stream())
                    .filter(deadline -> !deadline.at().isAfter(now))
                    .sorted(ORDER)
                    .filter(deadline -> after.isEmpty() || ORDER.compare(deadline, after.get()) > 0)
                    .limit(limit)
                    .toList();
        }

        @Override
        public void save(MatchTransition transition) {
            Match match = transition.match();
            if (stored.get(match.id()).stateVersion() != match.stateVersion() - 1) {
                throw new StaleMatchStateException(match.id(), match.stateVersion() - 1);
            }
            stored.put(match.id(), match);
        }

        @Override
        public boolean wasReady(UUID matchId, int roundNumber, Team team) {
            throw new UnsupportedOperationException();
        }
    }
}

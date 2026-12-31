package br.com.discstrike.match.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.engine.match.LaunchOutcome;
import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.LaunchCommand;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchDeadline;
import br.com.discstrike.match.domain.MatchTransition;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

/** Matches start in a distant past, so searching for deadlines never reaches the matches of other tests. */
@ServerIntegrationTest
class MatchCoordinatorIT {

    private static final Instant START = Instant.parse("2001-01-01T12:00:00Z");
    private static final Instant DEADLINE = START.plusSeconds(45);

    @Autowired
    private MatchCoordinator coordinator;
    @Autowired
    private MatchRepository matches;
    @Autowired
    private RoomService rooms;
    @Autowired
    private PlayerService players;
    @Autowired
    private MatchEngine engine;
    @Autowired
    private MatchRules rules;
    @Autowired
    private PhysicsConfig physics;
    @Autowired
    private TransactionOperations transaction;
    @Autowired
    private JdbcTemplate jdbc;

    private Match match;

    @BeforeEach
    void startAMatch() {
        match = startMatch();
    }

    @Test
    void theStoredMatchIsReadBackExactly() {
        assertThat(matches.findById(match.id())).contains(match);

        MatchTransition advanced = nextTurn(match.id()).orElseThrow();

        assertThat(matches.findById(match.id())).contains(advanced.match());
        assertThat(advanced.match().stateVersion()).isEqualTo(1);
    }

    @Test
    void aSimulatingMatchHasNoDeadlineAndIsReadBackExactly() {
        LaunchCommand command = new LaunchCommand(UUID.randomUUID(), match.starter(), 125, 635, 3.7, 68, 41);

        Match simulating = coordinator.coordinate(match.id(), current -> {
            MatchState launched = ((LaunchOutcome.Accepted) engine.launch(current.state(), command)).state();
            return Optional.of(current.advance(launched, Optional.empty(), List.of(), START));
        }).orElseThrow().match();

        assertThat(simulating.state().phase()).isEqualTo(MatchPhase.SIMULATING);
        assertThat(matches.findById(match.id())).contains(simulating);
        assertThat(dueAt(DEADLINE)).isEmpty();
    }

    @Test
    void aTransitionStoresItsCheckpointAndEventsAndKeepsTheInitialOnes() {
        nextTurn(match.id());

        assertThat(jdbc.queryForList(
                "select state_version from match_checkpoint where match_id = ? order by 1", Long.class, match.id()))
                .containsExactly(0L, 1L);
        assertThat(jdbc.queryForList("""
                select event_seq || ' ' || state_version || ' ' || event_type from match_event
                where match_id = ? order by event_seq""", String.class, match.id()))
                .containsExactly("1 0 MATCH_STARTED", "2 0 ROUND_STARTED", "3 0 TURN_STARTED", "4 1 TURN_STARTED");
    }

    @Test
    void aDecisionThatChangesNothingStoresNothing() {
        assertThat(coordinator.coordinate(match.id(), _ -> Optional.empty())).isEmpty();

        assertThat(matches.findById(match.id())).contains(match);
        assertThat(rows("match_checkpoint")).isEqualTo(1);
    }

    @Test
    void anUnknownMatchIsRefused() {
        assertThatThrownBy(() -> coordinator.coordinate(UUID.randomUUID(), _ -> Optional.empty()))
                .isInstanceOf(MatchNotFoundException.class);
    }

    /** Each change starts from the previous one, already committed: no version is refused or lost. */
    @RepeatedTest(5)
    void simultaneousChangesOfOneMatchAreSerialized() throws Exception {
        int changes = 8;

        inParallel(Collections.nCopies(changes, () -> nextTurn(match.id())));

        Match changed = matches.findById(match.id()).orElseThrow();
        assertThat(changed.stateVersion()).isEqualTo(changes);
        assertThat(changed.lastEventSeq()).isEqualTo(match.lastEventSeq() + changes);
        assertThat(changed.state().round().shotsUsed().red() + changed.state().round().shotsUsed().blue())
                .isEqualTo(changes);
    }

    /** Each transaction only ends after the other one is open too. */
    @Test
    void anotherMatchDoesNotWait() throws Exception {
        CountDownLatch bothInside = new CountDownLatch(2);
        List<Callable<Boolean>> changes = new ArrayList<>();
        for (UUID id : List.of(match.id(), startMatch().id())) {
            changes.add(() -> {
                boolean[] met = new boolean[1];
                coordinator.coordinate(id, _ -> {
                    bothInside.countDown();
                    met[0] = await(bothInside);
                    return Optional.empty();
                });
                return met[0];
            });
        }

        assertThat(inParallel(changes)).containsExactly(true, true);
    }

    /** Someone outside the coordinator, such as a second server, changes the match between the read and the write. */
    @Test
    void anObsoleteVersionIsRefusedWithoutStoringAnything() {
        assertThatThrownBy(() -> coordinator.coordinate(match.id(), current -> {
            changeFromOutside();
            return Optional.of(MatchFixture.nextTurn(current, DEADLINE));
        })).isInstanceOf(StaleMatchStateException.class);

        assertThat(jdbc.queryForObject("select state_version from match where id = ?", Long.class, match.id()))
                .isEqualTo(7);
        assertThat(rows("match_checkpoint")).isEqualTo(1);
        assertThat(rows("match_event")).isEqualTo(3);
    }

    @Test
    void aTransitionOfAnotherMatchIsRefusedWithoutStoringAnything() {
        Match other = startMatch();

        assertThatThrownBy(() -> coordinator.coordinate(
                match.id(), _ -> Optional.of(MatchFixture.nextTurn(other, DEADLINE))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(other.id().toString());

        assertThat(matches.findById(match.id())).contains(match);
        assertThat(matches.findById(other.id())).contains(other);
    }

    /** The current version is 1: both repeating it and skipping to 3 are refused. */
    @Test
    void aTransitionThatIsNotTheNextVersionIsRefusedWithoutStoringAnything() {
        Match current = nextTurn(match.id()).orElseThrow().match();
        MatchTransition repeated = MatchFixture.nextTurn(match, DEADLINE);
        MatchTransition skipped = MatchFixture.nextTurn(MatchFixture.nextTurn(current, DEADLINE).match(), DEADLINE);

        for (MatchTransition wrong : List.of(repeated, skipped)) {
            assertThatThrownBy(() -> coordinator.coordinate(match.id(), _ -> Optional.of(wrong)))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("cannot become");
        }

        assertThat(matches.findById(match.id())).contains(current);
        assertThat(rows("match_checkpoint")).isEqualTo(2);
        assertThat(rows("match_event")).isEqualTo(4);
    }

    @Test
    void aFailureWhileStoringUndoesTheWholeTransition() {
        jdbc.update("""
                insert into match_event (id, match_id, event_seq, state_version, event_type, payload)
                values (gen_random_uuid(), ?, 4, 0, 'TURN_STARTED', '{}')""", match.id());

        assertThatThrownBy(() -> nextTurn(match.id()))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(matches.findById(match.id())).contains(match);
        assertThat(rows("match_checkpoint")).isEqualTo(1);
    }

    @Test
    void isRefusedInsideAnotherTransaction() {
        assertThatThrownBy(() -> transaction.execute(_ -> nextTurn(match.id())))
                .isInstanceOf(IllegalStateException.class);

        assertThat(matches.findById(match.id())).contains(match);
    }

    @Test
    void findsDeadlinesFromTheirExactInstant() {
        MatchDeadline deadline = match.deadline().orElseThrow();
        assertThat(deadline.at()).isEqualTo(DEADLINE);

        assertThat(dueAt(DEADLINE.minusNanos(1_000))).isEmpty();
        assertThat(dueAt(DEADLINE)).containsExactly(deadline);
    }

    /** Every match of this class has the same deadline, so the pages depend on the order of the ids. */
    @Test
    void pagesOfEqualDeadlinesNeitherSkipNorRepeat() {
        startMatch();
        startMatch();
        List<MatchDeadline> all = matches.findDue(DEADLINE, Optional.empty(), 1_000);

        List<MatchDeadline> paged = new ArrayList<>();
        List<MatchDeadline> page = matches.findDue(DEADLINE, Optional.empty(), 2);
        while (!page.isEmpty()) {
            paged.addAll(page);
            page = matches.findDue(DEADLINE, Optional.of(page.getLast()), 2);
        }

        assertThat(all).hasSizeGreaterThanOrEqualTo(3).contains(match.deadline().orElseThrow());
        assertThat(paged).isEqualTo(all);
    }

    @RepeatedTest(5)
    void simultaneousSignalsOfOneDeadlineHaveOneEffect() throws Exception {
        MatchDeadline deadline = match.deadline().orElseThrow();
        // The deadline of the next turn is over too, so only phase and version stop the repeated signals.
        MatchDeadlines deadlines = new MatchDeadlines(matches, coordinator, MatchFixture::nextTurn,
                Clock.fixed(DEADLINE.plusSeconds(600), ZoneOffset.UTC), Runnable::run);

        List<Boolean> applied = inParallel(Collections.nCopies(6, () -> deadlines.expire(deadline).isPresent()));

        assertThat(applied).containsOnlyOnce(true);
        assertThat(matches.findById(match.id()).orElseThrow().stateVersion()).isEqualTo(1);
    }

    private Optional<MatchTransition> nextTurn(UUID id) {
        return coordinator.coordinate(id, current -> Optional.of(MatchFixture.nextTurn(current, DEADLINE)));
    }

    /** Ignores the matches left by the other tests of this class. */
    private List<MatchDeadline> dueAt(Instant now) {
        return matches.findDue(now, Optional.empty(), 1_000).stream()
                .filter(deadline -> deadline.matchId().equals(match.id()))
                .toList();
    }

    private void changeFromOutside() {
        try (ExecutorService other = Executors.newSingleThreadExecutor()) {
            other.submit(() -> jdbc.update("update match set state_version = 7 where id = ?", match.id())).get();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Integer rows(String table) {
        return jdbc.queryForObject("select count(*) from " + table + " where match_id = ?", Integer.class, match.id());
    }

    private Match startMatch() {
        UUID owner = newPlayer();
        UUID guest = newPlayer();
        UUID room = rooms.create(owner, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, guest, Optional.empty());
        rooms.setReady(room, owner, true);
        rooms.setReady(room, guest, true);
        MatchService starting = new MatchService(rooms, matches, engine, rules, physics, () -> Team.RED,
                Clock.fixed(START, ZoneOffset.UTC));
        return transaction.execute(_ -> starting.start(room, owner));
    }

    private UUID newPlayer() {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), "Ana").id();
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Runs all actions at the same instant and fails if any of them fails. */
    private static <T> List<T> inParallel(List<Callable<T>> actions) throws Exception {
        CountDownLatch ready = new CountDownLatch(actions.size());
        List<T> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(actions.size())) {
            List<Future<T>> pending = new ArrayList<>();
            for (Callable<T> action : actions) {
                pending.add(executor.submit(() -> {
                    ready.countDown();
                    ready.await();
                    return action.call();
                }));
            }
            for (Future<T> result : pending) {
                results.add(result.get());
            }
        }
        return results;
    }
}

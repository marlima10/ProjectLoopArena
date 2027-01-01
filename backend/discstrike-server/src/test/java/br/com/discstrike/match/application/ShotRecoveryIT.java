package br.com.discstrike.match.application;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.application.MatchView.SimulationStatus;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Shots accepted by a server that stopped before settling them (INT-01). A new process is a new runner, which knows
 * nothing about the simulations of the previous one; only the database is shared.
 */
@ServerIntegrationTest
class ShotRecoveryIT {

    private static final Instant NOW = Instant.parse("2090-01-01T12:00:00Z");
    private static final Instant RESTART = NOW.plusSeconds(30);
    private static final String TO_THE_CENTRE = "68.118";

    @Autowired
    private MatchCoordinator coordinator;
    @Autowired
    private MatchRepository matches;
    @Autowired
    private ShotRepository shots;
    @Autowired
    private AttendanceRepository attendances;
    @Autowired
    private DeadlinePolicy deadlines;
    @Autowired
    private RoomService rooms;
    @Autowired
    private PlayerService players;
    @Autowired
    private MatchRules rules;
    @Autowired
    private PhysicsConfig physics;
    @Autowired
    private TransactionOperations transaction;
    @Autowired
    private JdbcTemplate jdbc;

    private Match match;
    private UUID shot;
    /** What the players are told besides the durable events. */
    private final List<Object> notices = new ArrayList<>();

    /**
     * The process stops right after the commit, so the simulation is lost. Other classes share the database, and the
     * shots they left pending could fill the first batch.
     */
    @BeforeEach
    void stopAfterAccepting() {
        jdbc.update("update shot set status = 'FAILED_RECOVERY' where status = 'ACCEPTED'");
        startAMatch(physics);
        shot = launch(runner(NOW, _ -> { }));
    }

    @Test
    void aRestartSettlesTheAcceptedShotOnce() {
        recover(RESTART);
        recover(RESTART.plusSeconds(5));

        assertThat(status()).isEqualTo("SETTLED");
        Match settled = current();
        assertThat(settled.stateVersion()).isEqualTo(2);
        assertThat(settled.state().round().discs()).hasSize(1);
        assertThat(settled.state().round().shotsUsed().red()).isEqualTo(1);
        assertThat(settled.deadlineAt()).contains(RESTART.plusSeconds(45));
        assertThat(events()).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 TURN_STARTED");
    }

    @Test
    void theRecoveredResultIsTheOneOfTheInterruptedSimulation() {
        recover(RESTART);
        Match recovered = current();

        startAMatch(physics);
        shot = launch(runner(NOW, Runnable::run));

        assertThat(recovered.state().round().score()).isEqualTo(current().state().round().score());
        assertThat(recovered.state().round().discs()).usingRecursiveComparison().ignoringFields("id")
                .isEqualTo(current().state().round().discs());
    }

    @Test
    void aShotJustAcceptedIsLeftToItsOwnSimulation() {
        recover(NOW.plus(ShotRecovery.GRACE).minusNanos(1_000));
        assertThat(status()).isEqualTo("ACCEPTED");

        recover(NOW.plus(ShotRecovery.GRACE));
        assertThat(status()).isEqualTo("SETTLED");
    }

    @Test
    void aShotBeingSimulatedIsNotSimulatedAgain() {
        List<Runnable> tasks = new ArrayList<>();
        ShotRunner busy = runner(RESTART, tasks::add);
        busy.start(shot, current());

        recovery(busy, physics, RESTART).dispatchInterrupted();
        assertThat(status()).isEqualTo("ACCEPTED");

        tasks.forEach(Runnable::run);
        assertThat(status()).isEqualTo("SETTLED");
        assertThat(busy.isSimulating(match.id())).isFalse();
    }

    @RepeatedTest(5)
    void simultaneousRecoveriesHaveOneEffect() throws Exception {
        int processes = 4;
        CountDownLatch ready = new CountDownLatch(processes);
        try (ExecutorService executor = Executors.newFixedThreadPool(processes)) {
            List<Future<?>> pending = new ArrayList<>();
            for (int i = 0; i < processes; i++) {
                pending.add(executor.submit(() -> {
                    ready.countDown();
                    ready.await();
                    recover(RESTART);
                    return null;
                }));
            }
            for (Future<?> recovery : pending) {
                recovery.get();
            }
        }

        assertThat(status()).isEqualTo("SETTLED");
        assertThat(events()).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 TURN_STARTED");
    }

    /** The occupied event sequence makes the last write of the settlement fail. */
    @Test
    void aFailureWhileStoringIsTriedAgainWithoutBlockingTheMatch() {
        jdbc.update("""
                insert into match_event (id, match_id, event_seq, state_version, event_type, payload)
                values (gen_random_uuid(), ?, 6, 1, 'TURN_STARTED', '{}')""", match.id());
        Match before = current();

        recover(RESTART);

        assertThat(status()).isEqualTo("ACCEPTED");
        assertThat(current()).isEqualTo(before);
        assertThat(notices).containsExactly(
                new ShotInterrupted(match.id(), shot, SimulationStatus.RECOVERING, RESTART));

        jdbc.update("delete from match_event where match_id = ? and event_seq = 6", match.id());
        recover(RESTART.plusSeconds(1));

        assertThat(status()).isEqualTo("SETTLED");
        assertThat(current().stateVersion()).isEqualTo(2);
    }

    @Test
    void anotherPhysicsVersionBlocksTheShotWithoutInventingAResult() {
        Match before = current();

        recovery(runner(RESTART, Runnable::run), otherPhysics(), RESTART).dispatchInterrupted();

        assertBlocked(before);
        recover(RESTART.plusSeconds(1));
        assertBlocked(before);
        assertThat(notices).containsExactly(
                new ShotInterrupted(match.id(), shot, SimulationStatus.FAILED_RECOVERY, RESTART));
    }

    @Test
    void anotherRulesetBlocksTheShot() {
        jdbc.update("update match set ruleset_version = 'digital-9' where id = ?", match.id());
        Match before = current();

        recover(RESTART);

        assertBlocked(before);
    }

    @Test
    void anUnreadableCheckpointBlocksTheShot() {
        jdbc.update("update match_checkpoint set state = jsonb_set(state, '{schemaVersion}', '9') where match_id = ?",
                match.id());

        recover(RESTART);

        assertThat(status()).isEqualTo("FAILED_RECOVERY");
        assertThat(events()).containsExactly("4 1 SHOT_STARTED");
    }

    @Test
    void aMissingCheckpointBlocksTheShot() {
        jdbc.update("delete from match_checkpoint where match_id = ? and state_version = 1", match.id());

        recover(RESTART);

        assertThat(status()).isEqualTo("FAILED_RECOVERY");
    }

    @Test
    void aShotAcceptedInAnotherVersionIsBlocked() {
        jdbc.update("update shot set accepted_state_version = 9 where id = ?", shot);
        Match before = current();

        recover(RESTART);

        assertBlocked(before);
    }

    /** The players are told only once that the shot is late. */
    @Test
    void aRecoveryThatKeepsFailingIsToldOnce() {
        jdbc.update("""
                insert into match_event (id, match_id, event_seq, state_version, event_type, payload)
                values (gen_random_uuid(), ?, 6, 1, 'TURN_STARTED', '{}')""", match.id());
        ShotRecovery recovery = recovery(runner(RESTART, Runnable::run), physics, RESTART);

        recovery.dispatchInterrupted();
        recovery.dispatchInterrupted();

        assertThat(notices).hasSize(1);
        assertThat(status()).isEqualTo("ACCEPTED");
    }

    /** One blocked match does not stop the recovery of the others. */
    @Test
    void aBlockedShotDoesNotHideTheOthers() {
        jdbc.update("update match set ruleset_version = 'digital-9' where id = ?", match.id());
        UUID blocked = shot;
        startAMatch(physics);
        shot = launch(runner(NOW, _ -> { }));

        recover(RESTART);

        assertThat(status()).isEqualTo("SETTLED");
        assertThat(jdbc.queryForObject("select status from shot where id = ?", String.class, blocked))
                .isEqualTo("FAILED_RECOVERY");
    }

    /** ADR 023: the resignation stored before the stop still counts after the shot. */
    @Test
    void aResignationStoredBeforeTheStopEndsTheMatchAfterTheShot() {
        new AttendanceService(coordinator, attendances, deadlines, clock(NOW), _ -> { })
                .resign(match.id(), match.playerOf(Team.BLUE));

        recover(RESTART);

        assertThat(status()).isEqualTo("SETTLED");
        assertThat(current().state().phase()).isEqualTo(MatchPhase.ABANDONED);
        assertThat(current().state().winner()).contains(Team.RED);
        assertThat(events()).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 MATCH_FINISHED");
    }

    private void assertBlocked(Match before) {
        assertThat(status()).isEqualTo("FAILED_RECOVERY");
        assertThat(current()).isEqualTo(before);
        assertThat(events()).containsExactly("4 1 SHOT_STARTED");
        assertThat(jdbc.queryForObject("""
                select command_id is not null and result is null and settled_at is null from shot where id = ?""",
                Boolean.class, shot)).isTrue();
    }

    private void recover(Instant now) {
        recovery(runner(now, Runnable::run), physics, now).dispatchInterrupted();
    }

    private ShotRecovery recovery(ShotRunner runner, PhysicsConfig supported, Instant now) {
        return new ShotRecovery(shots, matches, coordinator, runner, supported, clock(now), notices::add,
                Runnable::run);
    }

    private ShotRunner runner(Instant now, Executor executor) {
        return new ShotRunner(coordinator, shots, attendances, rules, clock(now), ShotPlayback.IMMEDIATE, executor);
    }

    private void startAMatch(PhysicsConfig frozen) {
        UUID red = newPlayer();
        UUID blue = newPlayer();
        UUID room = rooms.create(red, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, blue, Optional.empty());
        rooms.setReady(room, red, true);
        rooms.setReady(room, blue, true);
        MatchService starting = new MatchService(
                rooms, matches, new MatchEngine(frozen, rules), rules, frozen, () -> Team.RED, clock(NOW));
        match = transaction.execute(_ -> starting.start(room, red));
    }

    private UUID launch(ShotRunner runner) {
        LaunchRequest request = new LaunchRequest(UUID.randomUUID(), 0, new BigDecimal("125"), new BigDecimal("635"),
                BigDecimal.ZERO, new BigDecimal(TO_THE_CENTRE), BigDecimal.ZERO);
        return new ShotService(coordinator, shots, attendances, runner, rules, clock(NOW))
                .launch(match.id(), match.playerOf(Team.RED), request).shotId();
    }

    private Match current() {
        return matches.findById(match.id()).orElseThrow();
    }

    private String status() {
        return jdbc.queryForObject("select status from shot where id = ?", String.class, shot);
    }

    private List<String> events() {
        return jdbc.queryForList("""
                select event_seq || ' ' || state_version || ' ' || event_type from match_event
                where match_id = ? and event_seq > 3 order by event_seq""", String.class, match.id());
    }

    private UUID newPlayer() {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), "Ana").id();
    }

    private static Clock clock(Instant now) {
        return Clock.fixed(now, ZoneOffset.UTC);
    }

    private static PhysicsConfig otherPhysics() {
        PhysicsConfig official = PhysicsConfig.java1();
        return new PhysicsConfig("java-2", official.ticksPerSecond(), official.solverPasses(),
                official.linearDeceleration(), official.angularDeceleration(), official.wallRestitution(),
                official.discRestitution(), official.contactFriction(), official.maxLaunchSpeed(),
                official.restSpeed(), official.restSpin(), official.settleTicks(), official.maxTicks());
    }
}

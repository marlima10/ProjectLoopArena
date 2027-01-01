package br.com.discstrike.match.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.ShotStatus;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Red always starts and plays on the left. Except in the first test, the simulation runs in the test thread. */
@ServerIntegrationTest
class ShotRunnerIT {

    /** Whole microseconds, as PostgreSQL stores them. The launch is always in time: matches start here too. */
    private static final Instant NOW = Instant.parse("2090-01-01T12:00:00Z");
    /** From x = 125 mm, stops at the centre of the target. */
    private static final String TO_THE_CENTRE = "68.118";
    private static final String WEAKEST = "3";
    /** Enough for the weakest launch to come to rest, but not for the one that reaches the target. */
    private static final int SHORT_LIMIT = 100;

    @Autowired
    private ShotService realShots;
    @Autowired
    private MatchCoordinator coordinator;
    @Autowired
    private MatchRepository matches;
    @Autowired
    private ShotRepository shots;
    @Autowired
    private AttendanceRepository attendances;
    @Autowired
    private RoomService rooms;
    @Autowired
    private PlayerService players;
    @Autowired
    private TransactionOperations transaction;
    @Autowired
    private JsonMapper json;
    @Autowired
    private JdbcTemplate jdbc;

    private MatchRules rules = MatchRules.digital03();
    private Match match;

    @Test
    void theServerSettlesAnAcceptedLaunchByItself() throws Exception {
        startAMatch(PhysicsConfig.java1());

        UUID shot = realShots.launch(match.id(), match.playerOf(Team.RED), request(0, Team.RED, TO_THE_CENTRE))
                .shotId();
        waitUntilSettled(shot);

        Match settled = current();
        assertThat(settled.state().phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(settled.state().round().turn()).isEqualTo(Team.BLUE);
        assertThat(settled.state().round().score()).isEqualTo(new TeamTally(5, 0));
        assertThat(settled.stateVersion()).isEqualTo(2);
        assertThat(events()).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 TURN_STARTED");
    }

    @Test
    void aSettledShotStoresItsResultWithTheMatchTheRoundAndTheEvents() {
        startAMatch(PhysicsConfig.java1());

        ShotReceipt receipt = launch(Team.RED, TO_THE_CENTRE);

        assertThat(receipt.status()).isEqualTo(ShotStatus.ACCEPTED);
        Match settled = current();
        assertThat(settled.deadlineAt()).contains(NOW.plusSeconds(45));
        assertThat(jdbc.queryForMap("""
                select status, settled_at = ?::timestamptz as on_time from shot where id = ?""",
                NOW.toString(), receipt.shotId())).containsEntry("status", "SETTLED").containsEntry("on_time", true);
        assertThat(round(1)).isEqualTo("IN_PROGRESS 5-0 extra 0");
        assertThat(lastSettledShots()).containsExactly(null, null, receipt.shotId());

        JsonNode result = json.readTree(jdbc.queryForObject(
                "select result::text from shot where id = ?", String.class, receipt.shotId()));
        assertThat(result.propertyNames())
                .containsExactlyInAnyOrder("schemaVersion", "discs", "score", "removedDiscIds", "metrics");
        assertThat(result.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(result.get("score")).isEqualTo(json.readTree("{\"RED\": 5, \"BLUE\": 0}"));
        assertThat(result.get("removedDiscIds").isEmpty()).isTrue();
        JsonNode disc = result.get("discs").get(0);
        assertThat(disc.get("xMm").asDouble()).isBetween(1_830.0, 1_850.0);
        assertThat(disc.get("vxMmPerSec").asDouble()).isZero();
        JsonNode metrics = result.get("metrics");
        assertThat(metrics.propertyNames()).containsExactlyInAnyOrder("distanceMm", "bounces", "hits");
        assertThat(metrics.get("distanceMm").asDouble()).isBetween(1_705.0, 1_725.0);

        JsonNode event = payload("SHOT_SETTLED");
        assertThat(event.propertyNames())
                .containsExactlyInAnyOrder("shotId", "discs", "score", "removedDiscIds", "metrics");
        assertThat(event.get("shotId").asString()).isEqualTo(receipt.shotId().toString());
        assertThat(event.get("discs")).isEqualTo(result.get("discs"));
    }

    /** The shot is already visible to other connections and another change of the same match does not wait. */
    @Test
    void theSimulationStartsAfterTheCommitWithoutHoldingTheMatch() {
        startAMatch(PhysicsConfig.java1());
        List<String> seen = new ArrayList<>();
        Executor inspecting = task -> {
            seen.add("transaction " + TransactionSynchronizationManager.isActualTransactionActive());
            seen.add("shots " + rows("shot"));
            seen.add("free " + anotherThreadCanUseTheMatch());
            task.run();
        };

        launchWith(runner(inspecting), Team.RED, WEAKEST);

        assertThat(seen).containsExactly("transaction false", "shots 1", "free true");
        assertThat(current().stateVersion()).isEqualTo(2);
    }

    @Test
    void aRetriedCommandIsNotSimulatedAgain() {
        startAMatch(PhysicsConfig.java1());
        LaunchRequest request = request(0, Team.RED, WEAKEST);
        List<Runnable> simulations = new ArrayList<>();
        ShotService service = service(runner(simulations::add));

        service.launch(match.id(), match.playerOf(Team.RED), request);
        service.launch(match.id(), match.playerOf(Team.RED), request);

        assertThat(simulations).hasSize(1);
    }

    @RepeatedTest(5)
    void simultaneousResultsOfOneShotHaveOneEffect() throws Exception {
        UUID shot = launchWithoutSimulating();
        Match simulating = current();
        int results = 6;
        CountDownLatch ready = new CountDownLatch(results);
        List<Boolean> applied = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(results)) {
            List<Future<Boolean>> pending = new ArrayList<>();
            for (int i = 0; i < results; i++) {
                pending.add(executor.submit(() -> {
                    ShotSimulation simulation = simulate(simulating);
                    ready.countDown();
                    ready.await();
                    return runner(Runnable::run).settle(shot, simulating, simulation).isPresent();
                }));
            }
            for (Future<Boolean> result : pending) {
                applied.add(result.get());
            }
        }

        assertThat(applied).containsOnlyOnce(true);
        assertThat(current().stateVersion()).isEqualTo(2);
        assertThat(events()).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 TURN_STARTED");
        assertThat(rows("match_checkpoint")).isEqualTo(3);
    }

    @Test
    void aResultOfAnObsoleteVersionIsIgnored() {
        UUID shot = launchWithoutSimulating();
        Match simulating = current();
        Match newer = coordinator.coordinate(match.id(), current -> Optional.of(
                current.advance(current.state(), Optional.empty(), List.of(), NOW))).orElseThrow().match();

        runner(Runnable::run).start(shot, simulating);

        assertThat(current()).isEqualTo(newer);
        assertThat(status(shot)).isEqualTo("ACCEPTED");
        assertThat(events()).containsExactly("4 1 SHOT_STARTED");
    }

    @Test
    void aResultOfAShotThatIsNoLongerAcceptedIsIgnored() {
        UUID shot = launchWithoutSimulating();
        Match simulating = current();
        jdbc.update("update shot set status = 'FAILED_RECOVERY' where id = ?", shot);

        runner(Runnable::run).start(shot, simulating);

        assertThat(current()).isEqualTo(simulating);
        assertThat(status(shot)).isEqualTo("FAILED_RECOVERY");
    }

    /** The match is still the simulated one, but the accepted shot belongs to another checkpoint of it. */
    @Test
    void aResultOfAShotAcceptedInAnotherVersionIsIgnored() {
        UUID shot = launchWithoutSimulating();
        Match simulating = current();
        jdbc.update("update shot set accepted_state_version = 9 where id = ?", shot);

        assertThat(runner(Runnable::run).settle(shot, simulating, simulate(simulating))).isEmpty();

        assertThat(current()).isEqualTo(simulating);
        assertThat(status(shot)).isEqualTo("ACCEPTED");
        assertThat(round(1)).isEqualTo("IN_PROGRESS 0-0 extra 0");
        assertThat(rows("match_checkpoint")).isEqualTo(2);
        assertThat(events()).containsExactly("4 1 SHOT_STARTED");
    }

    /** The occupied event sequence makes the last write fail, after the shot, the match and the round. */
    @Test
    void aFailureWhileStoringUndoesEverythingAndTheShotCanStillBeSettled() {
        UUID shot = launchWithoutSimulating();
        Match simulating = current();
        jdbc.update("""
                insert into match_event (id, match_id, event_seq, state_version, event_type, payload)
                values (gen_random_uuid(), ?, 6, 1, 'TURN_STARTED', '{}')""", match.id());

        assertThatThrownBy(() -> runner(Runnable::run).settle(shot, simulating, simulate(simulating)))
                .isInstanceOf(DataIntegrityViolationException.class);
        runner(Runnable::run).start(shot, simulating);

        assertThat(status(shot)).isEqualTo("ACCEPTED");
        assertThat(current()).isEqualTo(simulating);
        assertThat(round(1)).isEqualTo("IN_PROGRESS 0-0 extra 0");
        assertThat(rows("match_checkpoint")).isEqualTo(2);
        assertThat(rows("match_event")).isEqualTo(5);

        jdbc.update("delete from match_event where match_id = ? and event_seq = 6", match.id());
        runner(Runnable::run).start(shot, simulating);

        assertThat(status(shot)).isEqualTo("SETTLED");
        assertThat(current().stateVersion()).isEqualTo(2);
    }

    @Test
    void aFullExecutorDoesNotUndoTheAcceptedLaunch() {
        startAMatch(PhysicsConfig.java1());
        Executor full = _ -> {
            throw new RejectedExecutionException("full");
        };

        ShotReceipt receipt = launchWith(runner(full), Team.RED, WEAKEST);

        assertThat(receipt.status()).isEqualTo(ShotStatus.ACCEPTED);
        assertThat(status(receipt.shotId())).isEqualTo("ACCEPTED");
        assertThat(current().state().phase()).isEqualTo(MatchPhase.SIMULATING);
    }

    @Test
    void theFirstPhysicsFailureRestoresTheTableAndTheSameAttemptCanSucceed() {
        startAMatch(withTickLimit(SHORT_LIMIT));
        UUID redShot = launch(Team.RED, WEAKEST).shotId();
        Match before = current();

        UUID voided = launch(Team.BLUE, TO_THE_CENTRE).shotId();

        Match restored = current();
        assertThat(restored.state().phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(restored.state().round().turn()).isEqualTo(Team.BLUE);
        assertThat(restored.state().round().discs()).isEqualTo(before.state().round().discs()).hasSize(1);
        assertThat(restored.state().round().shotsUsed()).isEqualTo(new TeamTally(1, 0));
        assertThat(restored.deadlineAt()).contains(NOW.plusSeconds(45));
        assertThat(jdbc.queryForMap("""
                select status, result is null as no_result, settled_at is not null as ended
                from shot where id = ?""", voided))
                .isEqualTo(Map.of("status", "VOIDED", "no_result", true, "ended", true));
        assertThat(lastSettledShots()).last().isEqualTo(redShot);
        assertThat(events()).endsWith("7 3 SHOT_STARTED", "8 4 SHOT_VOIDED", "9 4 TURN_STARTED");
        JsonNode event = payload("SHOT_VOIDED");
        assertThat(event.propertyNames())
                .containsExactlyInAnyOrder("shotId", "team", "attempt", "reason", "discs");
        assertThat(event.get("shotId").asString()).isEqualTo(voided.toString());
        assertThat(event.get("team").asString()).isEqualTo("BLUE");
        assertThat(event.get("attempt").asInt()).isEqualTo(1);
        assertThat(event.get("reason").asString()).isEqualTo("PHYSICS_FAILURE");
        assertThat(event.get("discs").size()).isEqualTo(1);

        UUID repeated = launch(Team.BLUE, WEAKEST).shotId();

        assertThat(status(repeated)).isEqualTo("SETTLED");
        assertThat(jdbc.queryForList("select team_attempt from shot where id in (?, ?)", Integer.class, voided,
                repeated)).containsExactly(1, 1);
        assertThat(current().state().round().turn()).isEqualTo(Team.RED);
        assertThat(current().state().round().retryingShot()).isFalse();
    }

    @Test
    void theSecondPhysicsFailureInARowEndsTheMatchWithoutAWinner() {
        startAMatch(withTickLimit(SHORT_LIMIT));

        UUID first = launch(Team.RED, TO_THE_CENTRE).shotId();
        UUID second = launch(Team.RED, TO_THE_CENTRE).shotId();

        assertThat(List.of(status(first), status(second))).containsOnly("VOIDED");
        assertThat(current().state().phase()).isEqualTo(MatchPhase.ABANDONED);
        assertThat(matchRow()).isEqualTo("ABANDONED PHYSICS_FAILURE winner none ended true deadline false");
        assertThat(round(1)).isEqualTo("ABANDONED 0-0 extra 0");
        assertThat(events()).endsWith("7 3 SHOT_STARTED", "8 4 SHOT_VOIDED", "9 4 MATCH_FINISHED");
        assertThat(payload("MATCH_FINISHED")).isEqualTo(json.readTree("""
                {"winnerTeam": null, "endReason": "PHYSICS_FAILURE", "roundWins": {"RED": 0, "BLUE": 0}}"""));
    }

    @Test
    void aTieAndThenTheEndOfTheRoundStartTheInterval() {
        rules = shortRules(2);
        startAMatch(PhysicsConfig.java1());

        launch(Team.RED, WEAKEST);
        launch(Team.BLUE, WEAKEST);

        assertThat(round(1)).isEqualTo("IN_PROGRESS 0-0 extra 1");
        assertThat(payload("TIE_BREAK_STARTED")).isEqualTo(json.readTree("""
                {"extraPair": 1, "shotLimitPerTeam": 2, "starterTeam": "RED"}"""));

        // Another lane, clear of the discs left by the first pair.
        launch(Team.RED, TO_THE_CENTRE, "500");
        launch(Team.BLUE, WEAKEST, "500");

        Match interval = current();
        assertThat(interval.state().phase()).isEqualTo(MatchPhase.ROUND_INTERVAL);
        assertThat(interval.deadlineAt()).contains(NOW.plusSeconds(60));
        assertThat(round(1)).isEqualTo("FINISHED 3-0 extra 1 winner RED");
        assertThat(matchRow()).isEqualTo("ROUND_INTERVAL none winner none ended false deadline true");
        assertThat(payload("ROUND_FINISHED")).isEqualTo(json.readTree("""
                {"winnerTeam": "RED", "score": {"RED": 3, "BLUE": 0}, "roundWins": {"RED": 1, "BLUE": 0},
                 "intervalEndsAt": "2090-01-01T12:01:00Z"}"""));
    }

    @Test
    void theLastRoundEndsTheMatchWithAWinner() {
        rules = shortRules(1);
        startAMatch(PhysicsConfig.java1());

        launch(Team.RED, TO_THE_CENTRE);
        launch(Team.BLUE, WEAKEST);

        assertThat(current().state().phase()).isEqualTo(MatchPhase.FINISHED);
        assertThat(matchRow()).isEqualTo("FINISHED ROUNDS_WON winner RED ended true deadline false");
        assertThat(round(1)).isEqualTo("FINISHED 5-0 extra 0 winner RED");
        assertThat(events()).endsWith(
                "7 3 SHOT_STARTED", "8 4 SHOT_SETTLED", "9 4 ROUND_FINISHED", "10 4 MATCH_FINISHED");
        assertThat(payload("ROUND_FINISHED").get("intervalEndsAt").isNull()).isTrue();
        assertThat(payload("MATCH_FINISHED")).isEqualTo(json.readTree("""
                {"winnerTeam": "RED", "endReason": "ROUNDS_WON", "roundWins": {"RED": 1, "BLUE": 0}}"""));
    }

    private void startAMatch(PhysicsConfig physics) {
        UUID red = newPlayer();
        UUID blue = newPlayer();
        UUID room = rooms.create(red, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, blue, Optional.empty());
        rooms.setReady(room, red, true);
        rooms.setReady(room, blue, true);
        MatchService starting = new MatchService(
                rooms, matches, new MatchEngine(physics, rules), rules, physics, () -> Team.RED, clock());
        match = transaction.execute(_ -> starting.start(room, red));
    }

    private UUID launchWithoutSimulating() {
        startAMatch(PhysicsConfig.java1());
        return launchWith(runner(_ -> { }), Team.RED, WEAKEST).shotId();
    }

    private ShotReceipt launch(Team team, String power) {
        return launchWith(runner(Runnable::run), team, power);
    }

    private ShotReceipt launch(Team team, String power, String y) {
        return service(runner(Runnable::run)).launch(match.id(), match.playerOf(team),
                request(current().stateVersion(), team, power, y));
    }

    private ShotReceipt launchWith(ShotRunner runner, Team team, String power) {
        return service(runner).launch(match.id(), match.playerOf(team),
                request(current().stateVersion(), team, power));
    }

    private ShotService service(ShotRunner runner) {
        return new ShotService(coordinator, shots, attendances, runner, rules, clock());
    }

    private ShotRunner runner(Executor executor) {
        return new ShotRunner(coordinator, shots, attendances, rules, clock(), ShotPlayback.IMMEDIATE, executor);
    }

    private ShotSimulation simulate(Match simulating) {
        ShotSimulation simulation = simulating.engine(rules).simulate(simulating.state());
        simulation.runToEnd();
        return simulation;
    }

    private boolean anotherThreadCanUseTheMatch() {
        try (ExecutorService other = Executors.newSingleThreadExecutor()) {
            Future<?> change = other.submit(() -> coordinator.coordinate(match.id(), _ -> Optional.empty()));
            change.get(10, TimeUnit.SECONDS);
            return true;
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void waitUntilSettled(UUID shot) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while ("ACCEPTED".equals(status(shot))) {
            assertThat(System.nanoTime()).as("the shot was never settled").isLessThan(limit);
            Thread.sleep(20);
        }
    }

    private Match current() {
        return matches.findById(match.id()).orElseThrow();
    }

    private String status(UUID shot) {
        return jdbc.queryForObject("select status from shot where id = ?", String.class, shot);
    }

    private String round(int number) {
        return jdbc.queryForObject("""
                select concat(status, ' ', red_score, '-', blue_score, ' extra ', extra_pairs, ' winner ' || winner_team)
                from round where match_id = ? and number = ?""", String.class, match.id(), number);
    }

    private String matchRow() {
        return jdbc.queryForObject("""
                select concat_ws(' ', status, coalesce(end_reason, 'none'), 'winner', coalesce(winner_team, 'none'),
                    'ended', (ended_at is not null)::text, 'deadline', (deadline_at is not null)::text)
                from match where id = ?""", String.class, match.id());
    }

    /** Without the three events of the start. */
    private List<String> events() {
        return jdbc.queryForList("""
                select event_seq || ' ' || state_version || ' ' || event_type from match_event
                where match_id = ? and event_seq > 3 order by event_seq""", String.class, match.id());
    }

    private JsonNode payload(String type) {
        return json.readTree(jdbc.queryForObject("""
                select payload::text from match_event where match_id = ? and event_type = ?
                order by event_seq desc limit 1""", String.class, match.id(), type));
    }

    private List<UUID> lastSettledShots() {
        return jdbc.queryForList("""
                select last_settled_shot_id from match_checkpoint where match_id = ? order by state_version""",
                UUID.class, match.id());
    }

    private Integer rows(String table) {
        return jdbc.queryForObject("select count(*) from " + table + " where match_id = ?", Integer.class, match.id());
    }

    private UUID newPlayer() {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), "Ana").id();
    }

    private static LaunchRequest request(long version, Team team, String power) {
        return request(version, team, power, "635");
    }

    private static LaunchRequest request(long version, Team team, String power, String y) {
        return new LaunchRequest(UUID.randomUUID(), version, new BigDecimal(team == Team.RED ? "125" : "2415"),
                new BigDecimal(y), BigDecimal.ZERO, new BigDecimal(power), BigDecimal.ZERO);
    }

    private static Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    /** One attempt per team, so that two shots decide a round. */
    private static MatchRules shortRules(int roundsToWin) {
        MatchRules official = MatchRules.digital03();
        return new MatchRules("test", official.table(), official.launchLimits(), 1, roundsToWin);
    }

    private static PhysicsConfig withTickLimit(int maxTicks) {
        PhysicsConfig official = PhysicsConfig.java1();
        return new PhysicsConfig("test", official.ticksPerSecond(), official.solverPasses(),
                official.linearDeceleration(), official.angularDeceleration(), official.wallRestitution(),
                official.discRestitution(), official.contactFriction(), official.maxLaunchSpeed(),
                official.restSpeed(), official.restSpin(), official.settleTicks(), maxTicks);
    }
}

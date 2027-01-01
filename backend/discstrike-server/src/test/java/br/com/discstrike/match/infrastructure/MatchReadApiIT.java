package br.com.discstrike.match.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import br.com.discstrike.auth.infrastructure.TestSession;
import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.application.AttendanceRepository;
import br.com.discstrike.match.application.DeadlinePolicy;
import br.com.discstrike.match.application.MatchCoordinator;
import br.com.discstrike.match.application.MatchDeadlines;
import br.com.discstrike.match.application.MatchRepository;
import br.com.discstrike.match.application.MatchService;
import br.com.discstrike.match.application.ShotPlayback;
import br.com.discstrike.match.application.ShotRepository;
import br.com.discstrike.match.application.ShotRunner;
import br.com.discstrike.match.application.ShotService;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.LongStream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What a player reads after losing the live updates (INT-02). Red starts; the session is checked by ApiContractIT. */
@ServerIntegrationTest
class MatchReadApiIT {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private RoomService rooms;
    @Autowired
    private PlayerService players;
    @Autowired
    private MatchRepository matches;
    @Autowired
    private MatchCoordinator coordinator;
    @Autowired
    private ShotRepository shots;
    @Autowired
    private AttendanceRepository attendances;
    @Autowired
    private DeadlinePolicy deadlines;
    @Autowired
    private ShotRunner serverRunner;
    @Autowired
    private MatchEngine engine;
    @Autowired
    private MatchRules rules;
    @Autowired
    private PhysicsConfig physics;
    @Autowired
    private TransactionOperations transaction;
    @Autowired
    private JsonMapper json;
    @Autowired
    private JdbcTemplate jdbc;

    private UUID red;
    private UUID blue;
    private UUID room;
    private UUID match;

    private record Answer(int status, JsonNode body) {

        private String code() {
            return body.get("code").asString();
        }
    }

    @BeforeEach
    void startAMatch() {
        red = newPlayer("Ana");
        blue = newPlayer("Bia");
        room = rooms.create(red, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, blue, Optional.empty());
        match = startInTheRoom(Clock.systemUTC());
    }

    @AfterEach
    void forgetTheShots() {
        jdbc.update("update shot set status = 'FAILED_RECOVERY' where status = 'ACCEPTED' and match_id = ?", match);
    }

    @Test
    void bothPlayersReadTheSameOfficialSnapshot() throws Exception {
        UUID shot = launchAndSettle();

        JsonNode snapshot = read(red, "").body();

        assertThat(snapshot.propertyNames()).containsExactlyInAnyOrder("matchId", "rulesetVersion", "physicsVersion",
                "stateVersion", "lastEventSeq", "shotId", "frameSeq", "phase", "roundNumber", "turnTeam", "redSide",
                "shotsUsed", "shotLimitPerTeam", "score", "roundWins", "roundReady", "serverTime", "deadlineAt",
                "winnerTeam", "endReason", "players", "discs", "simulation");
        assertThat(snapshot.get("phase").asString()).isEqualTo("AIMING");
        assertThat(snapshot.get("stateVersion").asLong()).isEqualTo(2);
        assertThat(snapshot.get("lastEventSeq").asLong()).isEqualTo(6);
        assertThat(snapshot.get("shotsUsed")).isEqualTo(json.readTree("{\"RED\": 1, \"BLUE\": 0}"));
        assertThat(snapshot.get("players").get(0).get("displayName").asString()).isEqualTo("Ana");
        assertThat(snapshot.get("deadlineAt").asString()).endsWith("Z");
        assertThat(snapshot.get("simulation").isNull()).isTrue();
        // The same table, in the same units, as the result of the shot.
        assertThat(snapshot.get("discs")).isEqualTo(read(red, "/shots/" + shot).body().get("result").get("discs"));
        JsonNode other = read(blue, "").body();
        for (String field : List.of("stateVersion", "lastEventSeq", "deadlineAt", "discs", "score")) {
            assertThat(other.get(field)).isEqualTo(snapshot.get(field));
        }
    }

    @Test
    void aShotBeingSimulatedHasNoCurrentPositionsOnlyItsCheckpoint() throws Exception {
        List<Runnable> simulation = new ArrayList<>();
        UUID shot = launch(runner(simulation::add));

        JsonNode snapshot = read(blue, "").body();

        assertThat(snapshot.get("phase").asString()).isEqualTo("SIMULATING");
        assertThat(snapshot.get("shotId").asString()).isEqualTo(shot.toString());
        assertThat(snapshot.get("frameSeq").isNull()).isTrue();
        assertThat(snapshot.get("discs").isNull()).isTrue();
        assertThat(snapshot.get("deadlineAt").isNull()).isTrue();
        assertThat(snapshot.get("simulation").get("status").asString()).isEqualTo("RUNNING");
        JsonNode checkpoint = snapshot.get("simulation").get("checkpoint");
        assertThat(checkpoint.propertyNames())
                .containsExactlyInAnyOrder("stateVersion", "lastEventSeq", "createdAt", "discs");
        assertThat(checkpoint.get("stateVersion")).isEqualTo(snapshot.get("stateVersion"));
        assertThat(checkpoint.get("lastEventSeq")).isEqualTo(snapshot.get("lastEventSeq"));
        assertThat(checkpoint.get("discs").size()).isEqualTo(1);
        assertThat(checkpoint.get("discs").get(0).get("xMm").asDouble()).isEqualTo(125);
    }

    @Test
    void anInterruptedShotIsDeclaredAsRecoveringAndThenAsBlocked() throws Exception {
        UUID shot = launch(runner(_ -> { }));
        jdbc.update("update shot set accepted_at = now() - interval '1 minute' where id = ?", shot);

        JsonNode recovering = read(red, "").body();
        assertThat(recovering.get("simulation").get("status").asString()).isEqualTo("RECOVERING");
        assertThat(recovering.get("discs").isNull()).isTrue();
        assertThat(read(red, "/shots/" + shot).body().get("status").asString()).isEqualTo("ACCEPTED");

        jdbc.update("update shot set status = 'FAILED_RECOVERY' where id = ?", shot);

        JsonNode blocked = read(red, "").body();
        assertThat(blocked.get("simulation").get("status").asString()).isEqualTo("FAILED_RECOVERY");
        assertThat(blocked.get("stateVersion")).isEqualTo(recovering.get("stateVersion"));
        JsonNode stored = read(red, "/shots/" + shot).body();
        assertThat(stored.get("status").asString()).isEqualTo("FAILED_RECOVERY");
        assertThat(stored.get("result").isNull()).isTrue();
    }

    /** An old shot that this process still simulates is not declared as interrupted. */
    @Test
    void aLongSimulationIsNotARecovery() throws Exception {
        UUID shot = launch(runner(_ -> { }));
        jdbc.update("update shot set accepted_at = now() - interval '1 minute' where id = ?", shot);
        Match simulating = matches.findById(match).orElseThrow();
        List<String> seen = new ArrayList<>();
        coordinator.coordinate(match, _ -> {
            // While the match is held, the server cannot settle the shot.
            serverRunner.start(shot, simulating);
            seen.add(inAnotherThread(() -> read(red, "").body().get("simulation").get("status").asString()));
            return Optional.empty();
        });
        assertThat(seen).containsExactly("RUNNING");
        while (serverRunner.isSimulating(match)) {
            Thread.sleep(10);
        }
        assertThat(read(red, "").body().get("phase").asString()).isEqualTo("AIMING");
    }

    @Test
    void anUnreadableCheckpointIsARecoveryOnlyForThePlayers() throws Exception {
        jdbc.update("update match_checkpoint set state = jsonb_set(state, '{schemaVersion}', '9') where match_id = ?",
                match);

        Answer player = read(red, "");
        assertThat(player.status()).isEqualTo(503);
        assertThat(player.code()).isEqualTo("MATCH_RECOVERING");
        assertThat(resign(red).code()).isEqualTo("MATCH_RECOVERING");
        UUID stranger = newPlayer("Caio");
        for (Answer answer : List.of(read(stranger, ""), resign(stranger))) {
            assertThat(answer.status()).isEqualTo(404);
            assertThat(answer.code()).isEqualTo("MATCH_NOT_FOUND");
        }
        assertThat(read(red, "/events").status()).isEqualTo(200);
    }

    @Test
    void theIntervalAndTheEndAreInTheSnapshot() throws Exception {
        assertThat(read(red, "").body().get("roundReady").isNull()).isTrue();

        resign(red);

        JsonNode ended = read(blue, "").body();
        assertThat(ended.get("phase").asString()).isEqualTo("ABANDONED");
        assertThat(ended.get("winnerTeam").asString()).isEqualTo("BLUE");
        assertThat(ended.get("endReason").asString()).isEqualTo("RESIGNED");
        assertThat(ended.get("deadlineAt").isNull()).isTrue();
    }

    @Test
    void aSettledShotHasItsResultAndHidesTheCommand() throws Exception {
        UUID shot = launchAndSettle();

        JsonNode settled = read(blue, "/shots/" + shot).body();

        assertThat(settled.propertyNames()).containsExactlyInAnyOrder("matchId", "shotId", "kind", "team",
                "roundNumber", "attempt", "status", "acceptedStateVersion", "stateVersion", "acceptedAt", "settledAt",
                "result");
        assertThat(settled.get("status").asString()).isEqualTo("SETTLED");
        assertThat(settled.get("kind").asString()).isEqualTo("LAUNCH");
        assertThat(settled.get("team").asString()).isEqualTo("RED");
        assertThat(settled.get("acceptedStateVersion").asLong()).isEqualTo(1);
        assertThat(settled.get("stateVersion").asLong()).isEqualTo(2);
        assertThat(settled.get("result").propertyNames())
                .containsExactlyInAnyOrder("discs", "score", "removedDiscIds", "metrics");
        assertThat(settled.get("result").get("metrics").get("distanceMm").asDouble()).isPositive();
    }

    @Test
    void aTimeoutIsReadWithoutResult() throws Exception {
        Clock later = Clock.offset(Clock.systemUTC(), Duration.ofMinutes(1));
        Match aiming = matches.findById(match).orElseThrow();
        new MatchDeadlines(matches, coordinator, deadlines, later, Runnable::run)
                .expire(aiming.deadline().orElseThrow());
        UUID timeout = jdbc.queryForObject("select id from shot where match_id = ?", UUID.class, match);

        JsonNode shot = read(red, "/shots/" + timeout).body();

        assertThat(shot.get("kind").asString()).isEqualTo("TIMEOUT");
        assertThat(shot.get("status").asString()).isEqualTo("SETTLED");
        assertThat(shot.get("result").isNull()).isTrue();
    }

    @Test
    void strangersSeeTheSameAsInAMatchThatDoesNotExist() throws Exception {
        UUID shot = launchAndSettle();
        UUID stranger = newPlayer("Caio");

        for (String path : List.of("", "/shots/" + shot, "/events")) {
            Answer hidden = read(stranger, path);
            Answer missing = get(stranger, "/api/v1/matches/" + UUID.randomUUID() + path);
            assertThat(hidden.status()).isEqualTo(404);
            assertThat(hidden.code()).isEqualTo("MATCH_NOT_FOUND");
            assertThat(missing.status()).isEqualTo(404);
            assertThat(missing.body().get("detail")).isEqualTo(hidden.body().get("detail"));
        }
    }

    /** The same players are in both matches, so only the relation between shot and match can refuse it. */
    @Test
    void aShotOfAnotherMatchIsNotFound() throws Exception {
        UUID shot = launchAndSettle();
        resign(red);
        UUID first = match;
        match = startInTheRoom(Clock.systemUTC());

        assertThat(get(red, "/api/v1/matches/" + first + "/shots/" + shot).status()).isEqualTo(200);
        for (UUID wrong : List.of(shot, UUID.randomUUID())) {
            Answer answer = read(red, "/shots/" + wrong);
            assertThat(answer.status()).isEqualTo(404);
            assertThat(answer.code()).isEqualTo("SHOT_NOT_FOUND");
        }
    }

    @Test
    void eventsComeInOrderAndInPages() throws Exception {
        launchAndSettle();

        JsonNode all = read(blue, "/events").body();
        assertThat(all.propertyNames()).containsExactlyInAnyOrder("items", "lastEventSeq");
        assertThat(all.get("lastEventSeq").asLong()).isEqualTo(6);
        assertThat(sequences(all)).containsExactly(1L, 2L, 3L, 4L, 5L, 6L);
        JsonNode started = all.get("items").get(3);
        assertThat(started.propertyNames()).containsExactlyInAnyOrder("schemaVersion", "type", "eventId", "matchId",
                "eventSeq", "stateVersion", "serverTime", "payload");
        assertThat(started.get("type").asString()).isEqualTo("SHOT_STARTED");
        assertThat(started.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(started.get("stateVersion").asLong()).isEqualTo(1);
        assertThat(started.get("payload").get("team").asString()).isEqualTo("RED");
        assertThat(Instant.parse(started.get("serverTime").asString())).isNotNull();
        assertThat(all.toString()).doesNotContain("commandId", "displayName");

        assertThat(sequences(read(blue, "/events?afterSeq=0&limit=4").body())).containsExactly(1L, 2L, 3L, 4L);
        assertThat(sequences(read(blue, "/events?afterSeq=4&limit=4").body())).containsExactly(5L, 6L);
        for (int after : new int[] {6, 99}) {
            JsonNode end = read(blue, "/events?afterSeq=" + after).body();
            assertThat(end.get("items").isEmpty()).isTrue();
            assertThat(end.get("lastEventSeq").asLong()).isEqualTo(6);
        }
    }

    /** INT-02: nothing was published, but the snapshot and the events after the last one seen tell the same story. */
    @Test
    void whoMissedTheUpdatesCatchesUp() throws Exception {
        long seen = read(blue, "").body().get("lastEventSeq").asLong();
        launchAndSettle();

        JsonNode snapshot = read(blue, "").body();
        JsonNode missed = read(blue, "/events?afterSeq=" + seen).body();

        assertThat(sequences(missed)).containsExactly(4L, 5L, 6L);
        JsonNode last = missed.get("items").get(2);
        assertThat(last.get("eventSeq")).isEqualTo(snapshot.get("lastEventSeq"));
        assertThat(last.get("stateVersion")).isEqualTo(snapshot.get("stateVersion"));
        assertThat(missed.get("items").get(1).get("payload").get("discs")).isEqualTo(snapshot.get("discs"));
    }

    @Test
    void removedEventsNeedTheSnapshot() throws Exception {
        launchAndSettle();
        jdbc.update("delete from match_event where match_id = ? and event_seq <= 3", match);

        for (String query : List.of("", "?afterSeq=2", "?afterSeq=2&limit=1")) {
            Answer expired = read(red, "/events" + query);
            assertThat(expired.status()).isEqualTo(410);
            assertThat(expired.code()).isEqualTo("EVENT_HISTORY_EXPIRED");
        }
        assertThat(sequences(read(red, "/events?afterSeq=3").body())).containsExactly(4L, 5L, 6L);

        jdbc.update("delete from match_event where match_id = ? and event_seq = 5", match);
        assertThat(read(red, "/events?afterSeq=3").status()).isEqualTo(410);
        jdbc.update("delete from match_event where match_id = ?", match);
        assertThat(read(red, "/events?afterSeq=3").status()).isEqualTo(410);
        assertThat(read(red, "/events?afterSeq=6").status()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"afterSeq=-1", "afterSeq=x", "limit=0", "limit=101", "afterSeq=9223372036854775808"})
    void invalidEventPagesAreRefused(String query) throws Exception {
        Answer answer = read(red, "/events?" + query);

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.code()).isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    void theHistoryHasOnlyTheMatchesOfThePlayerNewestFirst() throws Exception {
        resign(blue);
        UUID first = match;
        UUID second = startInTheRoom(Clock.offset(Clock.systemUTC(), Duration.ofSeconds(5)));
        match = second;
        UUID stranger = newPlayer("Caio");

        JsonNode page = history(red, "").body();

        assertThat(page.propertyNames()).containsExactlyInAnyOrder("items", "page", "size", "totalItems");
        assertThat(page.get("size").asInt()).isEqualTo(20);
        assertThat(page.get("totalItems").asLong()).isEqualTo(2);
        assertThat(page.get("items").size()).isEqualTo(2);
        JsonNode playing = page.get("items").get(0);
        JsonNode ended = page.get("items").get(1);
        assertThat(playing.propertyNames()).containsExactlyInAnyOrder("matchId", "phase", "team", "opponent",
                "roundWins", "winnerTeam", "endReason", "startedAt", "endedAt");
        assertThat(playing.get("matchId").asString()).isEqualTo(second.toString());
        assertThat(playing.get("phase").asString()).isEqualTo("AIMING");
        assertThat(playing.get("endedAt").isNull()).isTrue();
        assertThat(ended.get("matchId").asString()).isEqualTo(first.toString());
        assertThat(ended.get("team").asString()).isEqualTo("RED");
        assertThat(ended.get("winnerTeam").asString()).isEqualTo("RED");
        assertThat(ended.get("endReason").asString()).isEqualTo("RESIGNED");
        assertThat(ended.get("opponent")).isEqualTo(json.readTree(
                "{\"playerId\": \"%s\", \"displayName\": \"Bia\"}".formatted(blue)));
        assertThat(ended.get("roundWins")).isEqualTo(json.readTree("{\"RED\": 0, \"BLUE\": 0}"));

        JsonNode older = history(red, "?page=1&size=1").body();
        assertThat(older.get("items").size()).isEqualTo(1);
        assertThat(older.get("items").get(0).get("matchId").asString()).isEqualTo(first.toString());
        assertThat(older.get("totalItems").asLong()).isEqualTo(2);
        JsonNode blueHistory = history(blue, "?size=1").body();
        assertThat(blueHistory.get("items").get(0).get("team").asString()).isEqualTo("BLUE");
        assertThat(history(stranger, "").body().get("items").isEmpty()).isTrue();
    }

    @Test
    void theHistoryCountsTheRoundsWon() throws Exception {
        jdbc.update("""
                update round set status = 'FINISHED', winner_team = 'BLUE', ended_at = now() where match_id = ?""",
                match);

        assertThat(history(red, "").body().get("items").get(0).get("roundWins"))
                .isEqualTo(json.readTree("{\"RED\": 0, \"BLUE\": 1}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "page=1001", "size=0", "size=101"})
    void invalidHistoryPagesAreRefused(String query) throws Exception {
        assertThat(history(red, "?" + query).status()).isEqualTo(400);
    }

    /** Every read sees one version: match, checkpoint, shot and events never come from different commits. */
    @Test
    void readsDuringChangesAreConsistent() throws Exception {
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> playing = executor.submit(() -> {
                for (int shot = 0; shot < 12; shot++) {
                    Match current = matches.findById(match).orElseThrow();
                    launch(runner(Runnable::run), current);
                }
            });
            while (!playing.isDone()) {
                JsonNode snapshot = read(red, "").body();
                boolean simulating = "SIMULATING".equals(snapshot.get("phase").asString());
                assertThat(snapshot.get("discs").isNull()).isEqualTo(simulating);
                assertThat(snapshot.get("shotId").isNull()).isEqualTo(!simulating);
                int used = snapshot.get("shotsUsed").get("RED").asInt() + snapshot.get("shotsUsed").get("BLUE").asInt();
                assertThat(snapshot.get("stateVersion").asInt()).isEqualTo(simulating ? 2 * used - 1 : 2 * used);
                JsonNode events = read(red, "/events").body();
                assertThat(sequences(events)).containsExactlyElementsOf(
                        LongStream.rangeClosed(1, events.get("lastEventSeq").asLong()).boxed().toList());
            }
            playing.get();
        }
        assertThat(read(red, "").body().get("stateVersion").asInt()).isEqualTo(24);
    }

    private UUID startInTheRoom(Clock clock) {
        rooms.setReady(room, red, true);
        rooms.setReady(room, blue, true);
        MatchService starting = new MatchService(rooms, matches, engine, rules, physics, () -> Team.RED, clock);
        return transaction.execute(_ -> starting.start(room, red)).id();
    }

    private UUID launchAndSettle() {
        return launch(runner(Runnable::run));
    }

    private UUID launch(ShotRunner runner) {
        return launch(runner, matches.findById(match).orElseThrow());
    }

    /** Each launch of a team uses another lane, so that discs never overlap. */
    private UUID launch(ShotRunner runner, Match current) {
        Team team = current.state().round().turn();
        int lane = 100 + 150 * current.state().round().shotsUsed().of(team);
        LaunchRequest request = new LaunchRequest(UUID.randomUUID(), current.stateVersion(),
                new BigDecimal(team == Team.RED ? "125" : "2415"), BigDecimal.valueOf(lane), BigDecimal.ZERO,
                new BigDecimal("3"), BigDecimal.ZERO);
        return new ShotService(coordinator, shots, attendances, runner, rules, Clock.systemUTC())
                .launch(match, current.playerOf(team), request).shotId();
    }

    private ShotRunner runner(Executor executor) {
        return new ShotRunner(coordinator, shots, attendances, rules, Clock.systemUTC(), ShotPlayback.IMMEDIATE,
                executor);
    }

    private Answer read(UUID player, String path) throws Exception {
        return get(player, "/api/v1/matches/" + match + path);
    }

    private Answer history(UUID player, String query) throws Exception {
        return get(player, "/api/v1/players/me/matches" + query);
    }

    private Answer get(UUID player, String uri) throws Exception {
        return answer(mockMvc.perform(
                MockMvcRequestBuilders.get(uri)
                        .with(TestSession.of(player))).andReturn().getResponse());
    }

    private Answer resign(UUID player) throws Exception {
        return answer(mockMvc.perform(post("/api/v1/matches/" + match + "/resign")
                .with(TestSession.of(player)).with(csrf())).andReturn().getResponse());
    }

    private Answer answer(MockHttpServletResponse response) {
        return new Answer(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    private static List<Long> sequences(JsonNode events) {
        return StreamSupport.stream(events.get("items").spliterator(), false)
                .map(event -> event.get("eventSeq").asLong()).toList();
    }

    private static <T> T inAnotherThread(Callable<T> action) {
        try (ExecutorService other = Executors.newSingleThreadExecutor()) {
            return other.submit(action).get();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private UUID newPlayer(String name) {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), name).id();
    }
}

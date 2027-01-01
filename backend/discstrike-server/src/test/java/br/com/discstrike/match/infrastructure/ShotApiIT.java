package br.com.discstrike.match.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import br.com.discstrike.auth.infrastructure.TestSession;
import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.application.AttendanceRepository;
import br.com.discstrike.match.application.MatchCoordinator;
import br.com.discstrike.match.application.MatchRepository;
import br.com.discstrike.match.application.MatchService;
import br.com.discstrike.match.application.ShotPlayback;
import br.com.discstrike.match.application.ShotReceipt;
import br.com.discstrike.match.application.ShotRepository;
import br.com.discstrike.match.application.ShotRunner;
import br.com.discstrike.match.application.ShotService;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchRefusal;
import br.com.discstrike.match.domain.MatchRefusedException;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Red always starts and plays on the left. Accepted shots stay in simulation until {@link #settle()}. No test transaction: what is read here was really
 * committed.
 */
@ServerIntegrationTest
class ShotApiIT {

    private static final String BODY = """
            {"commandId": "%s", "expectedStateVersion": %d, "position": {"xMm": 125, "yMm": 635},
             "angleDeg": 3.7, "powerPct": %s, "spinDegPerSec": -41.125}""";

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

    /** Keeps the simulation from starting by itself, so the answers during it do not depend on timing. */
    @MockitoBean
    private ShotRunner runner;

    private final UUID command = UUID.randomUUID();
    private UUID red;
    private UUID blue;
    private Match match;

    private record Answer(int status, JsonNode body) {

        private String text(String field) {
            return body.get(field).asString();
        }
    }

    @BeforeEach
    void startAMatch() {
        startAMatch(Instant.now());
    }

    private void startAMatch(Instant now) {
        red = newPlayer();
        blue = newPlayer();
        UUID room = rooms.create(red, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, blue, Optional.empty());
        rooms.setReady(room, red, true);
        rooms.setReady(room, blue, true);
        MatchService starting = new MatchService(rooms, matches, engine, rules, physics, () -> Team.RED, at(now));
        UUID id = transaction.execute(_ -> starting.start(room, red)).id();
        match = matches.findById(id).orElseThrow();
    }

    @Test
    void anAcceptedLaunchIsStoredBeforeTheAnswer() throws Exception {
        Answer answer = launch(red, body(command, 0, "68.5"));

        assertThat(answer.status()).isEqualTo(202);
        UUID shotId = UUID.fromString(answer.text("shotId"));
        assertThat(answer.body()).isEqualTo(json.readTree("""
                {"matchId": "%s", "shotId": "%s", "commandId": "%s", "status": "ACCEPTED", "stateVersion": 1}"""
                .formatted(match.id(), shotId, command)));

        Match simulating = matches.findById(match.id()).orElseThrow();
        assertThat(simulating.state().phase()).isEqualTo(MatchPhase.SIMULATING);
        assertThat(simulating.state().round().shotsUsed().red()).isEqualTo(1);
        assertThat(simulating.stateVersion()).isEqualTo(1);
        assertThat(simulating.lastEventSeq()).isEqualTo(4);
        assertThat(simulating.deadlineAt()).isEmpty();

        assertThat(jdbc.queryForMap("""
                select s.id, r.number::int as round, p.player_id, s.team, s.team_attempt::int as attempt, s.kind,
                    s.command_id, s.request_state_version, s.accepted_state_version, s.status,
                    concat_ws(' ', x_mm, y_mm, angle_deg, power_pct, spin_deg_s) as launch
                from shot s join round r on r.id = s.round_id join match_player p on p.id = s.match_player_id
                where s.match_id = ?""", match.id()))
                .containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                        Map.entry("id", shotId), Map.entry("round", 1), Map.entry("player_id", red),
                        Map.entry("team", "RED"), Map.entry("attempt", 1), Map.entry("kind", "LAUNCH"),
                        Map.entry("command_id", command), Map.entry("request_state_version", 0L),
                        Map.entry("accepted_state_version", 1L), Map.entry("status", "ACCEPTED"),
                        Map.entry("launch", "125.000 635.000 3.700 68.500 -41.125")));

        Map<String, Object> event = jdbc.queryForMap("""
                select event_type, state_version, payload::text as payload from match_event
                where match_id = ? and event_seq = 4""", match.id());
        assertThat(event).containsEntry("event_type", "SHOT_STARTED").containsEntry("state_version", 1L);
        assertThat(json.readTree((String) event.get("payload"))).isEqualTo(json.readTree(
                "{\"shotId\": \"%s\", \"team\": \"RED\", \"attempt\": 1}".formatted(shotId)));
        assertThat(rows("match_checkpoint")).isEqualTo(2);
    }

    @Test
    void anIdenticalRetryFindsTheSameShotEvenAfterTheMatchMovedOn() throws Exception {
        String shotId = launch(red, body(command, 0, "68.5")).text("shotId");

        Answer duringTheSimulation = launch(red, body(command, 0, "68.500"));
        settle();
        Answer afterIt = launch(red, body(command, 0, "68.5"));

        assertThat(duringTheSimulation.status()).isEqualTo(200);
        assertThat(duringTheSimulation.text("shotId")).isEqualTo(shotId);
        assertThat(duringTheSimulation.text("status")).isEqualTo("ACCEPTED");
        assertThat(duringTheSimulation.body().get("stateVersion").asLong()).isEqualTo(1);
        assertThat(afterIt.status()).isEqualTo(200);
        assertThat(afterIt.text("shotId")).isEqualTo(shotId);
        assertThat(afterIt.text("status")).isEqualTo("SETTLED");
        assertThat(afterIt.body().get("stateVersion").asLong()).isEqualTo(2);
        assertThat(rows("shot")).isEqualTo(1);
        assertThat(rows("match_event")).isEqualTo(6);
        verify(runner, times(1)).start(eq(UUID.fromString(shotId)), any());
    }

    @Test
    void theSameCommandWithAnotherBodyIsAConflict() throws Exception {
        launch(red, body(command, 0, "68.5"));

        for (String other : List.of(body(command, 0, "68.501"), body(command, 1, "68.5"),
                body(command, 0, "68.50001"), body(command, 0, "68.5").replace("\"yMm\": 635", "\"yMm\": 636"))) {
            assertRefused(launch(red, other), 409, "COMMAND_ID_CONFLICT", 1);
        }
        assertThat(rows("shot")).isEqualTo(1);
    }

    /** The other player neither finds the command nor is stopped by its identifier. */
    @Test
    void aCommandBelongsToItsPlayer() throws Exception {
        String shotId = launch(red, body(command, 0, "68.5")).text("shotId");
        assertRefused(launch(blue, body(command, 0, "68.5")), 409, "WRONG_TURN", 1);
        settle();

        Answer accepted = launch(blue, body(command, 2, "68.5").replace("\"xMm\": 125", "\"xMm\": 2415"));

        assertThat(accepted.status()).isEqualTo(202);
        assertThat(accepted.text("shotId")).isNotEqualTo(shotId);
    }

    @Test
    void refusesWhoIsNotInTheMatchWithoutRevealingIt() throws Exception {
        launch(red, body(command, 0, "68.5"));

        Answer stranger = launch(newPlayer(), body(command, 0, "68.5"));
        Answer unknown = send(request(UUID.randomUUID(), body(command, 0, "68.5"))
                .with(TestSession.of(red)).with(csrf()));

        assertThat(stranger.status()).isEqualTo(404);
        assertThat(stranger.text("code")).isEqualTo("MATCH_NOT_FOUND");
        assertThat(stranger.body().has("currentStateVersion")).isFalse();
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.text("code")).isEqualTo("MATCH_NOT_FOUND");
        assertThat(rows("shot")).isEqualTo(1);
    }

    @Test
    void needsASessionAndTheCsrfToken() throws Exception {
        String body = body(command, 0, "68.5");

        Answer withoutSession = send(request(match.id(), body).with(csrf()));
        Answer withoutToken = send(request(match.id(), body).with(TestSession.of(red)));
        Answer wrongToken = send(
                request(match.id(), body).with(TestSession.of(red)).with(csrf().useInvalidToken()));

        assertThat(withoutSession.status()).isEqualTo(401);
        assertThat(withoutSession.text("code")).isEqualTo("UNAUTHENTICATED");
        assertThat(List.of(withoutToken, wrongToken)).allSatisfy(answer -> {
            assertThat(answer.status()).isEqualTo(403);
            assertThat(answer.text("code")).isEqualTo("CSRF_INVALID");
        });
        assertNothingChanged();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "{}",
        "\"commandId\": null",
        "\"commandId\": \"abc\"",
        "\"expectedStateVersion\": null",
        "\"expectedStateVersion\": 0.5",
        "\"position\": null",
        "\"position\": {\"xMm\": 125}",
        "\"angleDeg\": null",
        "\"angleDeg\": NaN",
        "\"angleDeg\": \"NaN\"",
        "\"powerPct\": Infinity",
        "\"spinDegPerSec\": \"fast\"",
        "\"team\": \"BLUE\"",
        "\"expectedStateVersion\": \"0\"",
        "\"expectedStateVersion\": 0.0",
        "\"expectedStateVersion\": 9223372036854775808",
        "\"position\": {\"xMm\": \"125\", \"yMm\": 635}",
        "\"position\": {\"xMm\": 125, \"yMm\": \"635\"}",
        "\"angleDeg\": \"3.7\"",
        "\"powerPct\": \"68.5\"",
        "\"powerPct\": \"\"",
        "\"powerPct\": true",
        "\"spinDegPerSec\": \"-41.125\"",
    })
    void refusesAMalformedBody(String change) throws Exception {
        Answer answer = launch(red, malformed(change));

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.text("code")).isEqualTo("MALFORMED_REQUEST");
        assertNothingChanged();
    }

    @ParameterizedTest
    @CsvSource({
        "\"powerPct\": 68.5,      \"powerPct\": 2.999,    400, INVALID_PARAMETER",
        "\"powerPct\": 68.5,      \"powerPct\": 68.5001,  400, INVALID_PARAMETER",
        "\"powerPct\": 68.5,      \"powerPct\": 1e400,    400, INVALID_PARAMETER",
        "\"xMm\": 125,            \"xMm\": 34.999,        400, INVALID_POSITION",
        "'\"expectedStateVersion\": 0', '\"expectedStateVersion\": 1', 409, STALE_MATCH_STATE",
    })
    void refusesAnIllegalLaunch(String valid, String illegal, int status, String code) throws Exception {
        String body = body(command, 0, "68.5");
        assertThat(body).contains(valid);

        assertRefused(launch(red, body.replace(valid, illegal)), status, code, 0);

        assertNothingChanged();
    }

    @Test
    void refusesTheWrongTurnAndASecondLaunchDuringTheSimulation() throws Exception {
        assertRefused(launch(blue, body(command, 0, "68.5")), 409, "WRONG_TURN", 0);
        assertNothingChanged();

        launch(red, body(command, 0, "68.5"));

        assertRefused(launch(red, body(UUID.randomUUID(), 1, "68.5")), 409, "MATCH_NOT_AIMING", 1);
        assertThat(rows("shot")).isEqualTo(1);
    }

    /** The weakest launch stops inside the launch zone, so the next disc of the same team can overlap it. */
    @Test
    void refusesADiscOverAnother() throws Exception {
        launch(red, body(command, 0, "3"));
        DiscState resting = settle().round().discs().getFirst();
        coordinator.coordinate(match.id(), current -> Optional.of(current.advance(engine.timeout(current.state()),
                Optional.of(Instant.now().plusSeconds(45)), List.of(), Instant.now())));
        String x = BigDecimal.valueOf(resting.x() * 10).setScale(0, RoundingMode.HALF_UP).toString();

        assertRefused(launch(red, body(UUID.randomUUID(), 3, "68.5").replace("\"xMm\": 125", "\"xMm\": " + x)),
                409, "DISC_OVERLAP", 3);
    }

    @Test
    void theExactDeadlineIsTooLateButARetryIsNot() {
        Instant deadline = match.deadlineAt().orElseThrow();
        LaunchRequest request = new LaunchRequest(command, 0, new BigDecimal("125"), new BigDecimal("635"),
                BigDecimal.ZERO, new BigDecimal("68.5"), BigDecimal.ZERO);

        assertThatThrownBy(() -> shotsAt(deadline).launch(match.id(), red, request))
                .isInstanceOfSatisfying(MatchRefusedException.class,
                        exception -> assertThat(exception.refusal()).isEqualTo(MatchRefusal.DEADLINE_EXPIRED));
        assertNothingChanged();

        ShotReceipt accepted = shotsAt(deadline.minusNanos(1_000)).launch(match.id(), red, request);
        ShotReceipt retried = shotsAt(deadline.plusSeconds(60)).launch(match.id(), red, request);

        assertThat(accepted.repeated()).isFalse();
        assertThat(retried.repeated()).isTrue();
        assertThat(retried.shotId()).isEqualTo(accepted.shotId());
    }

    @Test
    void anExpiredDeadlineIsAConflict() throws Exception {
        startAMatch(Instant.parse("2001-01-01T12:00:00Z"));

        assertRefused(launch(red, body(command, 0, "68.5")), 409, "DEADLINE_EXPIRED", 0);
        assertNothingChanged();
    }

    @RepeatedTest(5)
    void onlyOneOfSeveralSimultaneousCommandsIsAccepted() throws Exception {
        List<String> bodies = IntStream.range(0, 6).mapToObj(_ -> body(UUID.randomUUID(), 0, "68.5")).toList();

        List<Answer> answers = launchTogether(bodies);

        assertThat(answers).filteredOn(answer -> answer.status() == 202).hasSize(1);
        assertThat(answers).filteredOn(answer -> answer.status() != 202).hasSize(5)
                .allSatisfy(answer -> assertRefused(answer, 409, "MATCH_NOT_AIMING", 1));
        assertThat(rows("shot")).isEqualTo(1);
        assertThat(matches.findById(match.id()).orElseThrow().stateVersion()).isEqualTo(1);
    }

    @RepeatedTest(5)
    void simultaneousRetriesFindTheSameShot() throws Exception {
        List<Answer> answers = launchTogether(Collections.nCopies(6, body(command, 0, "68.5")));

        assertThat(answers).extracting(Answer::status).containsOnly(200, 202).containsOnlyOnce(202);
        assertThat(answers).extracting(answer -> answer.text("shotId")).containsOnly(answers.getFirst().text("shotId"));
        assertThat(rows("shot")).isEqualTo(1);
    }

    /** Another process, outside the coordinator, holds the match and changes it while the launch is being stored. */
    @Test
    void aMatchChangedByAnotherProcessIsAConflictWithoutTheShot() throws Exception {
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<Answer> pending = transaction.execute(_ -> {
                jdbc.update("update match set event_seq = event_seq, state_version = 7 where id = ?", match.id());
                Future<Answer> launching = executor.submit(() -> launch(red, body(command, 0, "68.5")));
                waitUntilBlockedByThisTransaction();
                return launching;
            });
            Answer answer = pending.get(10, TimeUnit.SECONDS);

            assertThat(answer.status()).isEqualTo(409);
            assertThat(answer.text("code")).isEqualTo("STALE_MATCH_STATE");
        }
        assertThat(rows("shot")).isZero();
        assertThat(rows("match_checkpoint")).isEqualTo(1);
        assertThat(rows("match_event")).isEqualTo(3);
    }

    @Test
    void aFailureInTheEventsUndoesTheShot() {
        jdbc.update("""
                insert into match_event (id, match_id, event_seq, state_version, event_type, payload)
                values (gen_random_uuid(), ?, 4, 0, 'TURN_STARTED', '{}')""", match.id());

        assertThatThrownBy(() -> launch(red, body(command, 0, "68.5")))
                .hasRootCauseInstanceOf(SQLException.class);

        assertThat(rows("shot")).isZero();
        assertThat(rows("match_checkpoint")).isEqualTo(1);
        assertThat(matches.findById(match.id())).contains(match);
    }

    @Test
    void aFailureInTheShotUndoesTheTransition() {
        jdbc.update("""
                insert into shot (id, match_id, round_id, match_player_id, team, team_attempt, kind,
                    accepted_state_version, status, settled_at)
                select gen_random_uuid(), r.match_id, r.id, p.id, p.team, 8, 'TIMEOUT', 1, 'SETTLED', now()
                from round r join match_player p on p.match_id = r.match_id and p.team = 'BLUE'
                where r.match_id = ?""", match.id());
        LaunchRequest request = new LaunchRequest(command, 0, new BigDecimal("125"), new BigDecimal("635"),
                BigDecimal.ZERO, new BigDecimal("68.5"), BigDecimal.ZERO);

        assertThatThrownBy(() -> shotsAt(Instant.now()).launch(match.id(), red, request))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("shot_state_version_key");

        assertThat(rows("shot")).isEqualTo(1);
        assertThat(rows("match_event")).isEqualTo(3);
        assertThat(rows("match_checkpoint")).isEqualTo(1);
        assertThat(matches.findById(match.id())).contains(match);
    }

    /** Settles the shot in progress now, in this thread. */
    private MatchState settle() {
        UUID shotId = jdbc.queryForObject(
                "select id from shot where match_id = ? and status = 'ACCEPTED'", UUID.class, match.id());
        new ShotRunner(coordinator, shots, attendances, rules, Clock.systemUTC(), ShotPlayback.IMMEDIATE, Runnable::run)
                .start(shotId, matches.findById(match.id()).orElseThrow());
        MatchState settled = matches.findById(match.id()).orElseThrow().state();
        assertThat(settled.phase()).isEqualTo(MatchPhase.AIMING);
        return settled;
    }

    private void waitUntilBlockedByThisTransaction() {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from pg_locks l where not l.granted
                    and pg_backend_pid() = any(pg_blocking_pids(l.pid)))""", Boolean.class))) {
            assertThat(System.nanoTime()).as("the launch never reached the match row").isLessThan(limit);
            Thread.onSpinWait();
        }
    }

    private List<Answer> launchTogether(List<String> bodies) throws Exception {
        CountDownLatch ready = new CountDownLatch(bodies.size());
        List<Answer> answers = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(bodies.size())) {
            List<Future<Answer>> pending = new ArrayList<>();
            for (String body : bodies) {
                pending.add(executor.submit(() -> {
                    ready.countDown();
                    ready.await();
                    return launch(red, body);
                }));
            }
            for (Future<Answer> answer : pending) {
                answers.add(answer.get());
            }
        }
        return answers;
    }

    private Answer launch(UUID player, String body) throws Exception {
        return send(request(match.id(), body).with(TestSession.of(player)).with(csrf()));
    }

    private Answer send(MockHttpServletRequestBuilder request) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(request).andReturn().getResponse();
        return new Answer(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    private static MockHttpServletRequestBuilder request(UUID matchId, String body) {
        return post("/api/v1/matches/" + matchId + "/shots").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String body(UUID commandId, long version, String power) {
        return BODY.formatted(commandId, version, power);
    }

    /** Valid body with one field replaced, or added if it does not exist; whole bodies are used as they are. */
    private String malformed(String change) {
        if (!change.startsWith("\"")) {
            return change;
        }
        String field = change.substring(0, change.indexOf(':'));
        String body = body(command, 0, "68.5");
        return body.contains(field)
                ? body.replaceFirst(field + ": (\\{[^}]*}|[^,}]*)", Matcher.quoteReplacement(change))
                : body.replaceFirst("\\{", "{" + Matcher.quoteReplacement(change) + ", ");
    }

    private static void assertRefused(Answer answer, int status, String code, long currentVersion) {
        assertThat(answer.status()).as("%s", answer).isEqualTo(status);
        assertThat(answer.text("code")).isEqualTo(code);
        assertThat(answer.body().get("currentStateVersion").asLong()).isEqualTo(currentVersion);
    }

    private void assertNothingChanged() {
        assertThat(matches.findById(match.id())).contains(match);
        assertThat(rows("shot")).isZero();
        assertThat(rows("match_checkpoint")).isEqualTo(1);
        assertThat(rows("match_event")).isEqualTo(3);
    }

    private ShotService shotsAt(Instant now) {
        return new ShotService(coordinator, shots, attendances, runner, rules, at(now));
    }

    private static Clock at(Instant now) {
        return Clock.fixed(now.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }

    private Integer rows(String table) {
        return jdbc.queryForObject("select count(*) from " + table + " where match_id = ?", Integer.class, match.id());
    }

    private UUID newPlayer() {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), "Ana").id();
    }
}

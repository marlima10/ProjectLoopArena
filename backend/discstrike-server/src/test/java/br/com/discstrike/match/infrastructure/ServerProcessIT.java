package br.com.discstrike.match.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.discstrike.shared.ServerProcess;
import br.com.discstrike.shared.ServerProcess.Answer;
import br.com.discstrike.shared.ServerProcess.Session;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

/**
 * What only the server in a process of its own can show, through HTTP and with the production settings: the searches
 * for deadlines and interrupted shots are on. The database belongs to this class alone.
 */
class ServerProcessIT {

    private final PostgreSQLContainer database = new PostgreSQLContainer("postgres:18.7-trixie");
    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;

    /** A match in which {@code launcher} has the first turn, and the command that player sends. */
    private record Game(UUID room, String path, UUID launcher, UUID opponent, String launch) {

        private UUID id() {
            return UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
        }
    }

    @BeforeEach
    void startTheDatabase() {
        database.start();
        dataSource = new DriverManagerDataSource(
                database.getJdbcUrl(), database.getUsername(), database.getPassword());
        jdbc = new JdbcTemplate(dataSource);
    }

    @AfterEach
    void stopTheDatabase() {
        database.stop();
    }

    /**
     * INT-01 with two processes, one after the other. The first is killed with the settlement of a shot still open;
     * the second shares only the PostgreSQL with it.
     */
    @Test
    void aShotAcceptedBeforeACrashIsSettledOnceByTheNextProcess() throws Exception {
        Game interrupted;
        Game resigned;
        String shot;
        String shotBeforeResigning;
        Session oldSession;

        try (ServerProcess first = ServerProcess.start("server-before-crash", database);
                Connection blocker = dataSource.getConnection()) {
            interrupted = startAMatch(first);
            resigned = startAMatch(first);
            oldSession = first.login(interrupted.launcher());

            // Stored, this event refuses every settlement of the match, so the shot is still pending at the crash.
            try (Connection committed = dataSource.getConnection()) {
                occupyEvent(committed, resigned, 6);
            }
            shotBeforeResigning = launch(first, resigned);
            Answer resignation = first.send(
                    first.login(resigned.opponent()), "POST", resigned.path() + "/resign", "");
            assertThat(resignation.status()).isEqualTo(202);

            // Not committed, it makes the settlement wait inside its transaction.
            blocker.setAutoCommit(false);
            occupyEvent(blocker, interrupted, 6);
            shot = launch(first, interrupted);
            await("the settlement to be open", () -> jdbc.queryForObject(
                    "select exists (select 1 from pg_stat_activity where cardinality(pg_blocking_pids(pid)) > 0)",
                    Boolean.class));

            first.kill();
            assertThat(first.isRunning()).isFalse();
            blocker.rollback();
        }
        await("the transactions of the dead process to end", () -> jdbc.queryForObject("""
                select count(*) = 0 from pg_stat_activity
                where datname = current_database() and backend_type = 'client backend' and pid <> pg_backend_pid()""",
                Boolean.class));
        jdbc.update("delete from match_event where match_id = ? and event_seq = 6", resigned.id());

        for (Game game : List.of(interrupted, resigned)) {
            assertThat(shots(game)).containsExactly("ACCEPTED no result");
            assertThat(events(game)).containsExactly("4 1 SHOT_STARTED");
            assertThat(checkpoints(game)).containsExactly(0L, 1L);
            assertThat(matchRow(game)).isEqualTo("SIMULATING 1 4");
        }

        Instant restart = Instant.now();
        try (ServerProcess second = ServerProcess.start("server-after-crash", database)) {
            assertThat(second.get(oldSession, interrupted.path()).status()).isEqualTo(401);
            Session launcher = second.login(interrupted.launcher());
            JsonNode settled = waitUntilSettled(second, launcher, interrupted, shot);

            Instant settledAt = Instant.parse(settled.get("settledAt").asString());
            assertThat(settledAt).isAfter(restart);
            JsonNode snapshot = second.get(launcher, interrupted.path()).body();
            assertThat(snapshot.get("phase").asString()).isEqualTo("AIMING");
            assertThat(snapshot.get("stateVersion").asLong()).isEqualTo(2);
            assertThat(snapshot.get("lastEventSeq").asLong()).isEqualTo(6);
            assertThat(Instant.parse(snapshot.get("deadlineAt").asString())).isEqualTo(settledAt.plusSeconds(45));
            assertThat(snapshot.get("discs").size()).isEqualTo(1);
            assertThat(snapshot.get("discs")).isEqualTo(settled.get("result").get("discs"));
            assertThat(snapshot.get("shotsUsed").get("RED").asInt() + snapshot.get("shotsUsed").get("BLUE").asInt())
                    .isEqualTo(1);
            JsonNode missed = second.get(launcher, interrupted.path() + "/events?afterSeq=4").body();
            assertThat(missed.get("items").size()).isEqualTo(2);
            assertThat(missed.get("items").get(0).get("payload").get("discs")).isEqualTo(snapshot.get("discs"));

            Answer retry = second.send(launcher, "POST", interrupted.path() + "/shots", interrupted.launch());
            assertThat(retry.status()).isEqualTo(200);
            assertThat(retry.text("shotId")).isEqualTo(shot);
            assertThat(retry.text("status")).isEqualTo("SETTLED");

            Session opponent = second.login(resigned.opponent());
            waitUntilSettled(second, opponent, resigned, shotBeforeResigning);
            JsonNode ended = second.get(opponent, resigned.path()).body();
            assertThat(ended.get("phase").asString()).isEqualTo("ABANDONED");
            assertThat(ended.get("endReason").asString()).isEqualTo("RESIGNED");
            assertThat(ended.get("winnerTeam").asString()).isEqualTo(teamOf(ended, resigned.launcher()));
            assertThat(second.get(opponent, "/api/v1/rooms/" + resigned.room()).text("status")).isEqualTo("OPEN");

            // Two more searches for interrupted shots find nothing to do.
            TimeUnit.SECONDS.sleep(3);
        }

        assertThat(events(interrupted)).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 TURN_STARTED");
        assertThat(matchRow(interrupted)).isEqualTo("AIMING 2 6");
        assertThat(events(resigned)).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 MATCH_FINISHED");
        assertThat(matchRow(resigned)).isEqualTo("ABANDONED 2 6");
        for (Game game : List.of(interrupted, resigned)) {
            assertThat(shots(game)).containsExactly("SETTLED result");
            assertThat(checkpoints(game)).containsExactly(0L, 1L, 2L);
        }
    }

    /** Only a real servlet container sends an unexpected failure to the error page. */
    @Test
    void anUnexpectedFailureAnswersTheDocumentedErrorAndTheCommandCanBeRepeated() throws Exception {
        try (ServerProcess server = ServerProcess.start("server-with-failures", database)) {
            Game game = startAMatch(server);
            Session launcher = server.login(game.launcher());
            try (Connection committed = dataSource.getConnection()) {
                occupyEvent(committed, game, 4);
            }

            Answer failed = server.send(launcher, "POST", game.path() + "/shots", game.launch());

            assertThat(failed.status()).isEqualTo(500);
            assertThat(failed.contentType()).startsWith("application/problem+json");
            assertThat(failed.body().propertyNames())
                    .containsExactlyInAnyOrder("type", "title", "status", "detail", "code");
            assertThat(failed.text("code")).isEqualTo("INTERNAL_ERROR");
            assertThat(shots(game)).isEmpty();
            assertThat(matchRow(game)).isEqualTo("AIMING 0 3");

            // Refused before reaching the application.
            Answer malformed = server.get(launcher, game.path() + "/%2e%2e;x");
            assertThat(malformed.status()).isEqualTo(400);
            assertThat(malformed.contentType()).startsWith("application/problem+json");
            assertThat(malformed.text("code")).isEqualTo("MALFORMED_REQUEST");

            jdbc.update("delete from match_event where match_id = ? and event_seq = 4", game.id());
            assertThat(server.send(launcher, "POST", game.path() + "/shots", game.launch()).status()).isEqualTo(202);
        }
    }

    private Game startAMatch(ServerProcess server) throws Exception {
        UUID owner = newPlayer();
        UUID guest = newPlayer();
        Session ownerSession = server.login(owner);
        Session guestSession = server.login(guest);
        String room = server.send(ownerSession, "POST", "/api/v1/rooms", """
                {"name": "Sala", "visibility": "PUBLIC", "mode": "SINGLE"}""").text("id");
        String path = "/api/v1/rooms/" + room;
        server.send(guestSession, "POST", path + "/join", "{}");
        for (Session session : List.of(ownerSession, guestSession)) {
            assertThat(server.send(session, "PUT", path + "/ready", "{\"ready\": true}").status()).isEqualTo(200);
        }
        Answer started = server.send(ownerSession, "POST", path + "/start", "");
        assertThat(started.status()).isEqualTo(201);

        // The owner is red, which plays on the left in the first round; who starts is drawn.
        boolean redStarts = "RED".equals(started.text("turnTeam"));
        String launch = """
                {"commandId": "%s", "expectedStateVersion": 0, "position": {"xMm": %s, "yMm": 635},
                 "angleDeg": 0, "powerPct": 68.118, "spinDegPerSec": 0}"""
                .formatted(UUID.randomUUID(), redStarts ? "125" : "2415");
        return new Game(UUID.fromString(room), "/api/v1/matches/" + started.text("matchId"),
                redStarts ? owner : guest, redStarts ? guest : owner, launch);
    }

    private static String launch(ServerProcess server, Game game) throws Exception {
        Answer accepted = server.send(server.login(game.launcher()), "POST", game.path() + "/shots", game.launch());
        assertThat(accepted.status()).isEqualTo(202);
        assertThat(accepted.text("status")).isEqualTo("ACCEPTED");
        return accepted.text("shotId");
    }

    /** The first launch of a match needs the sequence 4 to be accepted, and then 5 and 6 to be settled. */
    private static void occupyEvent(Connection connection, Game game, long eventSeq) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                insert into match_event (id, match_id, event_seq, state_version, event_type, payload)
                values (gen_random_uuid(), ?, ?, 0, 'TURN_STARTED', '{}')""")) {
            insert.setObject(1, game.id());
            insert.setLong(2, eventSeq);
            insert.executeUpdate();
        }
    }

    private static JsonNode waitUntilSettled(ServerProcess server, Session session, Game game, String shot)
            throws Exception {
        String path = game.path() + "/shots/" + shot;
        await("the shot to be settled", () -> !"ACCEPTED".equals(server.get(session, path).text("status")));
        JsonNode settled = server.get(session, path).body();
        assertThat(settled.get("status").asString()).isEqualTo("SETTLED");
        return settled;
    }

    private static void await(String what, Callable<Boolean> condition) throws Exception {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!condition.call()) {
            assertThat(System.nanoTime()).as("waited too long for %s", what).isLessThan(limit);
            Thread.sleep(50);
        }
    }

    private static String teamOf(JsonNode snapshot, UUID player) {
        for (JsonNode candidate : snapshot.get("players")) {
            if (candidate.get("playerId").asString().equals(player.toString())) {
                return candidate.get("team").asString();
            }
        }
        throw new IllegalArgumentException("The player is not in the match");
    }

    private UUID newPlayer() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into player (id, oidc_issuer, oidc_subject, display_name) values (?, 'issuer', ?, 'Ana')",
                id, id.toString());
        return id;
    }

    private List<String> shots(Game game) {
        return jdbc.queryForList("""
                select status || case when result is null then ' no result' else ' result' end
                from shot where match_id = ?""", String.class, game.id());
    }

    /** Without the three events of the start. */
    private List<String> events(Game game) {
        return jdbc.queryForList("""
                select event_seq || ' ' || state_version || ' ' || event_type from match_event
                where match_id = ? and event_seq > 3 order by event_seq""", String.class, game.id());
    }

    private List<Long> checkpoints(Game game) {
        return jdbc.queryForList("select state_version from match_checkpoint where match_id = ? order by 1",
                Long.class, game.id());
    }

    private String matchRow(Game game) {
        return jdbc.queryForObject("select concat_ws(' ', status, state_version, event_seq) from match where id = ?",
                String.class, game.id());
    }
}

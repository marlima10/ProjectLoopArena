package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.auth.infrastructure.TestLoginServer;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.lobby.application.InvitedRoom;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.application.AttendanceRepository;
import br.com.discstrike.match.application.MatchRepository;
import br.com.discstrike.match.application.MatchService;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.core.env.Environment;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Players, rooms and matches for the tests of the transport, and what a browser of one of them does. */
@TestComponent
class RealtimeScenario {

    private static final Duration LIMIT = Duration.ofSeconds(10);

    private final HttpClient http = HttpClient.newHttpClient();
    private final Environment environment;
    private final PlayerService players;
    private final RoomService rooms;
    private final MatchService matchService;
    private final MatchRepository matches;
    private final AttendanceRepository attendances;
    private final TransactionOperations transaction;
    private final JsonMapper json;

    RealtimeScenario(
            Environment environment, PlayerService players, RoomService rooms, MatchService matchService,
            MatchRepository matches, AttendanceRepository attendances, TransactionOperations transaction,
            JsonMapper json) {
        this.environment = environment;
        this.players = players;
        this.rooms = rooms;
        this.matchService = matchService;
        this.matches = matches;
        this.attendances = attendances;
        this.transaction = transaction;
        this.json = json;
    }

    /** Session cookie and CSRF token, as a browser keeps them. */
    record Login(String cookie, String csrfHeader, String csrfToken) {}

    record Table(UUID roomId, UUID matchId, UUID owner, UUID guest) {}

    UUID newPlayer() {
        return players.signIn(new ExternalIdentity("http://issuer", UUID.randomUUID().toString()), "Ana").id();
    }

    /** Private room with two players and a match in progress. */
    Table startMatch() {
        UUID owner = newPlayer();
        UUID guest = newPlayer();
        InvitedRoom invited = rooms.create(owner, new RoomName("Sala"), RoomVisibility.PRIVATE);
        UUID room = invited.room().id();
        rooms.join(room, guest, invited.inviteCode());
        rooms.setReady(room, owner, true);
        rooms.setReady(room, guest, true);
        return new Table(room, matchService.start(room, owner).id(), owner, guest);
    }

    Login login(UUID player) throws IOException, InterruptedException {
        return login(player, Map.of());
    }

    /** New login in the session of the browser, which keeps its data under a new ID. */
    Login loginAgain(UUID player, Login current) throws IOException, InterruptedException {
        return login(player, Map.of("Cookie", current.cookie()));
    }

    JsonNode get(Login login, String path) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(address("http", path)).timeout(LIMIT)
                .header("Cookie", login.cookie()).build(), BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new AssertionError(path + " answered " + response.statusCode());
        }
        return json.readTree(response.body());
    }

    int logout(Login login) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(address("http", "/api/v1/auth/logout")).timeout(LIMIT)
                .header("Cookie", login.cookie()).header(login.csrfHeader(), login.csrfToken())
                .POST(BodyPublishers.noBody()).build(), BodyHandlers.discarding()).statusCode();
    }

    /** Open socket, before the CONNECT. */
    StompTestClient open(Login login) {
        return StompTestClient.open(http, address("ws", "/ws"),
                Map.of("Cookie", login.cookie(), "Origin", RealtimeIntegrationTest.ORIGIN));
    }

    int refusalOf(Map<String, String> headers) {
        return StompTestClient.refusalOf(http, address("ws", "/ws"), headers);
    }

    StompTestClient connect(Login login) throws InterruptedException {
        StompTestClient client = open(login);
        client.send("CONNECT", Map.of("accept-version", "1.2", "heart-beat", "0,0",
                login.csrfHeader(), login.csrfToken()), "");
        String answer = client.receive().command();
        if (!answer.equals("CONNECTED")) {
            throw new AssertionError("The CONNECT was answered with " + answer);
        }
        return client;
    }

    StompTestClient connect(UUID player) throws IOException, InterruptedException {
        return connect(login(player));
    }

    /** Instant since which the player is away, if so. */
    Optional<Instant> awaySince(Table table, UUID player) {
        return transaction.execute(_ -> {
            Match match = matches.findById(table.matchId()).orElseThrow();
            Team team = match.teamOf(player).orElseThrow();
            return Optional.ofNullable(attendances.find(table.matchId()).disconnectedAt().get(team));
        });
    }

    void waitUntilAway(Table table, UUID player) throws InterruptedException {
        waitUntil(table, player, Optional::isPresent);
    }

    void waitUntilBack(Table table, UUID player) throws InterruptedException {
        waitUntil(table, player, Optional::isEmpty);
    }

    String textOf(String problem, String field) {
        return json.readTree(problem).get(field).asString();
    }

    private void waitUntil(Table table, UUID player, Predicate<Optional<Instant>> expected)
            throws InterruptedException {
        long limit = System.nanoTime() + LIMIT.toNanos();
        while (!expected.test(awaySince(table, player))) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("The presence did not change: " + awaySince(table, player));
            }
            Thread.sleep(20);
        }
    }

    private Login login(UUID player, Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(address("http", "/api/v1/auth/csrf")).timeout(LIMIT)
                .header(TestLoginServer.LOGIN_HEADER, player.toString());
        headers.forEach(request::header);
        HttpResponse<String> response = http.send(request.build(), BodyHandlers.ofString());
        JsonNode csrf = json.readTree(response.body());
        return new Login(response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0],
                csrf.get("headerName").asString(), csrf.get("token").asString());
    }

    private URI address(String scheme, String path) {
        return URI.create(scheme + "://127.0.0.1:" + environment.getRequiredProperty("local.server.port") + path);
    }
}

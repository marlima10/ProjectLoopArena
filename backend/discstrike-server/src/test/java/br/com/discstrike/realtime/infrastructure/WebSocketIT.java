package br.com.discstrike.realtime.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.realtime.infrastructure.RealtimeScenario.Login;
import br.com.discstrike.realtime.infrastructure.RealtimeScenario.Table;
import br.com.discstrike.realtime.infrastructure.StompTestClient.Frame;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.apache.catalina.Context;
import org.apache.catalina.session.ManagerBase;
import org.apache.catalina.session.StandardSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpUserRegistry;

/** Real sockets against the real server: session, origin, CSRF, destinations, limits and presence. */
@RealtimeIntegrationTest
class WebSocketIT {

    private static final int PROTOCOL_ERROR = 1002;
    private static final int POLICY_VIOLATION = 1008;
    private static final int TOO_BIG = 1009;

    @Autowired
    private RealtimeScenario scenario;
    @Autowired
    private RoomService rooms;
    @Autowired
    private SimpMessagingTemplate broker;
    @Autowired
    private SimpUserRegistry users;
    @Autowired
    private ServletWebServerApplicationContext server;

    @Test
    void theHandshakeNeedsALoginSession() {
        assertThat(scenario.refusalOf(Map.of("Origin", RealtimeIntegrationTest.ORIGIN))).isEqualTo(401);
        assertThat(scenario.refusalOf(Map.of("Origin", RealtimeIntegrationTest.ORIGIN,
                "Cookie", "DISCSTRIKE_SESSION=0123456789ABCDEF0123456789ABCDEF"))).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "https://evil.example", "http://arena.example", "https://arena.example:8443", "https://arena.example.evil",
        "https://sub.arena.example", "https://arena.example/", "null", "*",
    })
    void theHandshakeNeedsTheExactOrigin(String origin) throws Exception {
        Login login = scenario.login(scenario.newPlayer());

        assertThat(scenario.refusalOf(Map.of("Cookie", login.cookie(), "Origin", origin))).isEqualTo(403);
    }

    @Test
    void theHandshakeNeedsAnOriginEvenFromTheSameHost() throws Exception {
        Login login = scenario.login(scenario.newPlayer());
        int port = server.getWebServer().getPort();

        assertThat(scenario.refusalOf(Map.of("Cookie", login.cookie()))).isEqualTo(403);
        assertThat(scenario.refusalOf(
                Map.of("Cookie", login.cookie(), "Origin", "http://127.0.0.1:" + port))).isEqualTo(403);
    }

    @Test
    void theUserIsThePlayerOfTheSessionAndHeartbeatsAreNegotiated() throws Exception {
        UUID player = scenario.newPlayer();
        Login login = scenario.login(player);
        try (StompTestClient client = scenario.open(login)) {
            client.send("CONNECT", Map.of("accept-version", "1.2", "heart-beat", "10000,10000",
                    "login", UUID.randomUUID().toString(), login.csrfHeader(), login.csrfToken()), "");

            Frame connected = client.receive();

            assertThat(connected.command()).isEqualTo("CONNECTED");
            assertThat(connected.headers()).containsEntry("version", "1.2")
                    .containsEntry("heart-beat", "10000,10000").containsEntry("user-name", player.toString());
        }
    }

    @Test
    void theConnectNeedsTheCsrfTokenOfTheSameSession() throws Exception {
        Login login = scenario.login(scenario.newPlayer());
        Login other = scenario.login(scenario.newPlayer());

        for (Optional<String> token : List.of(Optional.<String>empty(), Optional.of("wrong"),
                Optional.of(other.csrfToken()))) {
            try (StompTestClient client = scenario.open(login)) {
                Map<String, String> headers = new HashMap<>(Map.of("accept-version", "1.2"));
                token.ifPresent(value -> headers.put(login.csrfHeader(), value));
                client.send("CONNECT", headers, "");

                assertRefused(client, "CSRF_INVALID", 403);
            }
        }
    }

    @Test
    void nothingIsAcceptedBeforeTheConnect() throws Exception {
        Table table = scenario.startMatch();
        try (StompTestClient client = scenario.open(scenario.login(table.owner()))) {
            client.subscribe("1", eventsOf(table));

            assertRefused(client, "MALFORMED_REQUEST", 400);
        }
    }

    @Test
    void aSecondConnectIsRefused() throws Exception {
        Login login = scenario.login(scenario.newPlayer());
        try (StompTestClient client = scenario.connect(login)) {
            client.send("CONNECT", Map.of("accept-version", "1.2", login.csrfHeader(), login.csrfToken()), "");

            assertRefused(client, "MALFORMED_REQUEST", 400);
        }
    }

    @Test
    void participantsReceiveWhatIsPublishedInTheirRoomAndMatch() throws Exception {
        Table table = scenario.startMatch();
        try (StompTestClient owner = scenario.connect(table.owner());
                StompTestClient guest = scenario.connect(table.guest())) {
            for (String destination : List.of(
                    eventsOf(table), framesOf(table), "/topic/rooms/" + table.roomId() + "/events")) {
                for (StompTestClient client : List.of(owner, guest)) {
                    client.subscribe(destination, destination);
                }
                waitFor(() -> subscribersOf(destination) == 2);

                broker.convertAndSend(destination, (Object) Map.of("type", "TEST"));

                for (StompTestClient client : List.of(owner, guest)) {
                    Frame message = client.receive();
                    assertThat(message.command()).isEqualTo("MESSAGE");
                    assertThat(message.headers()).containsEntry("destination", destination);
                    assertThat(message.body()).isEqualTo("{\"type\":\"TEST\"}");
                }
            }
        }
    }

    @Test
    void aPrivateQueueReachesOnlyItsPlayer() throws Exception {
        UUID player = scenario.newPlayer();
        UUID other = scenario.newPlayer();
        try (StompTestClient mine = scenario.connect(player); StompTestClient theirs = scenario.connect(other)) {
            for (String queue : List.of("/queue/notifications", "/queue/errors")) {
                mine.subscribe(queue, "/user" + queue);
                theirs.subscribe(queue, "/user" + queue);
                waitFor(() -> subscribersOf("/user" + queue) == 2);

                broker.convertAndSendToUser(player.toString(), queue, Map.of("for", "player"));
                broker.convertAndSendToUser(other.toString(), queue, Map.of("for", "other"));

                assertThat(mine.receive().body()).isEqualTo("{\"for\":\"player\"}");
                assertThat(theirs.receive().body()).isEqualTo("{\"for\":\"other\"}");
            }
            assertThat(mine.hasNoFrame() && theirs.hasNoFrame()).isTrue();
        }
    }

    @Test
    void strangersGetTheSameAnswerForExistingAndUnknownResources() throws Exception {
        Table table = scenario.startMatch();
        Table another = scenario.startMatch();
        UUID unknown = UUID.randomUUID();

        for (String destination : List.of(eventsOf(table), framesOf(table),
                "/topic/rooms/" + table.roomId() + "/events", "/topic/matches/" + unknown + "/events",
                "/topic/matches/" + unknown + "/frames", "/topic/rooms/" + unknown + "/events")) {
            // A player of another match, not just anyone.
            try (StompTestClient client = scenario.connect(another.owner())) {
                client.subscribe("1", destination);

                assertRefused(client, "FORBIDDEN", 403);
            }
        }
        assertThat(scenario.awaySince(table, table.owner())).isEmpty();
    }

    @Test
    void whoOnlySeesAPublicRoomDoesNotReceiveItsEvents() throws Exception {
        UUID room = rooms.create(scenario.newPlayer(), new RoomName("Aberta"), RoomVisibility.PUBLIC).room().id();
        try (StompTestClient client = scenario.connect(scenario.newPlayer())) {
            client.subscribe("1", "/topic/rooms/" + room + "/events");

            assertRefused(client, "FORBIDDEN", 403);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/topic/**", "/topic/matches/*/events", "/topic/matches/{id}/events", "/topic/lobby", "/queue/notifications",
        "/user/queue/other", "/user/*/queue/notifications", "/queue/errors-user1", "/app/shots", "",
    })
    void destinationsOutsideTheCatalogAreRefused(String destination) throws Exception {
        try (StompTestClient client = scenario.connect(scenario.newPlayer())) {
            client.subscribe("1", destination);

            assertRefused(client, "FORBIDDEN", 403);
        }
    }

    @ParameterizedTest
    @CsvSource({"SEND,forged", "MESSAGE,forged", "ACK,''", "NACK,''", "BEGIN,''", "COMMIT,''", "ABORT,''"})
    void aClientNeverPublishes(String command, String body) throws Exception {
        Table table = scenario.startMatch();
        try (StompTestClient victim = scenario.connect(table.guest());
                StompTestClient client = scenario.connect(table.owner())) {
            victim.subscribe("1", eventsOf(table));
            waitFor(() -> subscribersOf(eventsOf(table)) == 1);

            client.send(command, Map.of("destination", eventsOf(table), "id", "1", "transaction", "1",
                    "subscription", "1", "message-id", "1"), body);

            assertRefused(client, "FORBIDDEN", 403);
            broker.convertAndSend(eventsOf(table), "official");
            assertThat(victim.receive().body()).isEqualTo("official");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/user/queue/notifications", "/app/shots", "/user/x/queue/errors"})
    void aClientDoesNotSendToAnyOtherDestination(String destination) throws Exception {
        try (StompTestClient client = scenario.connect(scenario.newPlayer())) {
            client.send("SEND", Map.of("destination", destination), "{}");

            assertRefused(client, "FORBIDDEN", 403);
        }
    }

    @Test
    void whoLeavesTheRoomStopsReceivingItsEvents() throws Exception {
        UUID owner = scenario.newPlayer();
        UUID guest = scenario.newPlayer();
        UUID room = rooms.create(owner, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, guest, Optional.empty());
        String events = "/topic/rooms/" + room + "/events";
        try (StompTestClient staying = scenario.connect(owner); StompTestClient leaving = scenario.connect(guest)) {
            staying.subscribe("1", events);
            leaving.subscribe("1", events);
            leaving.subscribe("2", "/user/queue/notifications");
            waitFor(() -> subscribersOf(events) == 2 && subscribersOf("/user/queue/notifications") >= 1);
            rooms.leave(room, guest);

            broker.convertAndSend(events, "after");
            broker.convertAndSendToUser(guest.toString(), "/queue/notifications", "still connected");

            assertThat(staying.receive().body()).contains("PLAYER_LEFT");
            assertThat(staying.receive().body()).isEqualTo("after");
            assertThat(leaving.receive().body()).isEqualTo("still connected");
            assertThat(leaving.hasNoFrame()).isTrue();
        }
    }

    @Test
    void logoutClosesEveryConnectionOfTheSessionAndOnlyThem() throws Exception {
        Table table = scenario.startMatch();
        Login login = scenario.login(table.owner());
        try (StompTestClient first = scenario.connect(login); StompTestClient second = scenario.connect(login);
                StompTestClient otherDevice = scenario.connect(table.owner())) {
            first.subscribe("1", eventsOf(table));
            second.subscribe("1", eventsOf(table));
            otherDevice.subscribe("1", eventsOf(table));
            waitFor(() -> subscribersOf(eventsOf(table)) == 3);

            assertThat(scenario.logout(login)).isEqualTo(204);

            assertThat(first.closeCode()).isEqualTo(POLICY_VIOLATION);
            assertThat(second.closeCode()).isEqualTo(POLICY_VIOLATION);
            waitFor(() -> subscribersOf(eventsOf(table)) == 1);
            broker.convertAndSend(eventsOf(table), "after");
            assertThat(otherDevice.receive().body()).isEqualTo("after");
            assertThat(first.hasNoFrame() && second.hasNoFrame()).isTrue();
            assertThat(scenario.awaySince(table, table.owner())).isEmpty();
        }
        assertThat(scenario.refusalOf(Map.of("Cookie", login.cookie(), "Origin", RealtimeIntegrationTest.ORIGIN)))
                .isEqualTo(401);
    }

    @Test
    void anExpiredSessionClosesItsConnectionAndThePlayerIsAway() throws Exception {
        Table table = scenario.startMatch();
        Login login = scenario.login(table.owner());
        try (StompTestClient client = scenario.connect(login)) {
            client.subscribe("1", eventsOf(table));
            waitFor(() -> subscribersOf(eventsOf(table)) == 1);

            expire(login);

            assertThat(client.closeCode()).isEqualTo(POLICY_VIOLATION);
            scenario.waitUntilAway(table, table.owner());
        }
    }

    /** The interval between the end of the session and the end of the socket, made long by silencing the listeners. */
    @Test
    void anInvalidSessionReceivesNothingEvenWhileItsSocketIsOpen() throws Exception {
        Table table = scenario.startMatch();
        Login login = scenario.login(table.owner());
        String notifications = "/user/queue/notifications";
        try (StompTestClient client = scenario.connect(login);
                StompTestClient otherDevice = scenario.connect(table.owner())) {
            for (StompTestClient each : List.of(client, otherDevice)) {
                each.subscribe("1", eventsOf(table));
                each.subscribe("2", framesOf(table));
                each.subscribe("3", "/topic/rooms/" + table.roomId() + "/events");
                each.subscribe("4", notifications);
            }
            waitFor(() -> users.getUser(table.owner().toString()).getSessions().stream()
                    .mapToInt(session -> session.getSubscriptions().size()).sum() == 8);

            ((StandardSession) sessions().findSession(login.cookie().split("=", 2)[1])).expire(false);
            broker.convertAndSend(eventsOf(table), "event");
            broker.convertAndSend(framesOf(table), "frame");
            broker.convertAndSend("/topic/rooms/" + table.roomId() + "/events", "room");
            broker.convertAndSendToUser(table.owner().toString(), "/queue/notifications", "private");

            assertThat(List.of(otherDevice.receive().body(), otherDevice.receive().body(),
                    otherDevice.receive().body(), otherDevice.receive().body()))
                    .containsExactlyInAnyOrder("event", "frame", "room", "private");
            assertThat(client.staysOpenFor(Duration.ofMillis(300))).isTrue();
            assertThat(client.hasNoFrame()).isTrue();

            client.heartbeat();
            assertRefused(client, "UNAUTHENTICATED", 401);
        }
    }

    @Test
    void aNewLoginInTheSameSessionClosesTheConnectionsOfThePreviousUser() throws Exception {
        Table table = scenario.startMatch();
        Login login = scenario.login(table.owner());
        try (StompTestClient client = scenario.connect(login)) {
            client.subscribe("1", eventsOf(table));
            waitFor(() -> subscribersOf(eventsOf(table)) == 1);

            scenario.loginAgain(scenario.newPlayer(), login);

            assertThat(client.closeCode()).isEqualTo(POLICY_VIOLATION);
            scenario.waitUntilAway(table, table.owner());
        }
    }

    @Test
    void onlyTheLastConnectionToTheMatchCounts() throws Exception {
        Table table = scenario.startMatch();
        StompTestClient firstTab = scenario.connect(table.owner());
        StompTestClient secondTab = scenario.connect(table.owner());
        // Connected, but not to the match.
        try (StompTestClient lobby = scenario.connect(table.owner())) {
            lobby.subscribe("1", "/user/queue/notifications");
            firstTab.subscribe("1", eventsOf(table));
            firstTab.subscribe("2", framesOf(table));
            secondTab.subscribe("1", eventsOf(table));
            waitFor(() -> subscribersOf(eventsOf(table)) == 2 && subscribersOf(framesOf(table)) == 1);

            firstTab.close();
            waitFor(() -> subscribersOf(eventsOf(table)) == 1);
            assertThat(scenario.awaySince(table, table.owner())).isEmpty();

            secondTab.close();
            scenario.waitUntilAway(table, table.owner());
            assertThat(scenario.awaySince(table, table.guest())).isEmpty();
        }
    }

    @Test
    void comingBackEndsTheAbsenceAndLeavingAgainStartsAnother() throws Exception {
        Table table = scenario.startMatch();
        StompTestClient before = scenario.connect(table.owner());
        before.subscribe("1", eventsOf(table));
        before.close();
        scenario.waitUntilAway(table, table.owner());
        Instant firstAbsence = scenario.awaySince(table, table.owner()).orElseThrow();

        try (StompTestClient after = scenario.connect(table.owner())) {
            // The connection alone is not a return: it has to be to the match.
            assertThat(scenario.awaySince(table, table.owner())).contains(firstAbsence);
            after.subscribe("1", framesOf(table));
            scenario.waitUntilBack(table, table.owner());

            after.send("UNSUBSCRIBE", Map.of("id", "1"), "");
            scenario.waitUntilAway(table, table.owner());
            assertThat(scenario.awaySince(table, table.owner()).orElseThrow()).isAfter(firstAbsence);
        }
    }

    @Test
    void aDisconnectFrameEndsThePresenceEvenIfTheSocketStaysOpen() throws Exception {
        Table table = scenario.startMatch();
        try (StompTestClient client = scenario.connect(table.owner())) {
            client.subscribe("1", eventsOf(table));
            client.send("DISCONNECT", Map.of("receipt", "bye"), "");

            assertThat(client.receive()).satisfies(receipt -> {
                assertThat(receipt.command()).isEqualTo("RECEIPT");
                assertThat(receipt.headers()).containsEntry("receipt-id", "bye");
            });
            assertThat(scenario.awaySince(table, table.owner())).isPresent();

            client.subscribe("2", eventsOf(table));
            assertThat(client.receive().command()).isEqualTo("ERROR");
            assertThat(scenario.awaySince(table, table.owner())).isPresent();
        }
    }

    @Test
    void thePlayerIsPresentAfterManyQuickReconnections() throws Exception {
        Table table = scenario.startMatch();
        Login login = scenario.login(table.owner());
        StompTestClient current = scenario.connect(login);
        current.subscribe("1", eventsOf(table));
        for (int i = 0; i < 20; i++) {
            StompTestClient next = scenario.connect(login);
            StompTestClient previous = current;
            Thread closing = Thread.ofVirtual().start(previous::close);
            next.subscribe("1", eventsOf(table));
            closing.join();
            current = next;
        }
        // Handled after the last subscription to the match, and only by the connection that is left.
        current.subscribe("2", "/user/queue/errors");
        waitFor(() -> {
            Set<SimpSession> open = users.getUser(table.owner().toString()).getSessions();
            return open.size() == 1 && open.iterator().next().getSubscriptions().size() == 2;
        });

        assertThat(scenario.awaySince(table, table.owner())).isEmpty();
        current.close();
        scenario.waitUntilAway(table, table.owner());
    }

    @Test
    void aPlayerHasALimitOfConnections() throws Exception {
        UUID player = scenario.newPlayer();
        Login login = scenario.login(player);
        List<StompTestClient> clients = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            clients.add(scenario.connect(login));
        }

        assertThat(scenario.open(login).closeCode()).isEqualTo(POLICY_VIOLATION);

        clients.removeFirst().close();
        waitFor(() -> users.getUser(player.toString()).getSessions().size() == 9);
        clients.add(scenario.connect(login));
        for (StompTestClient client : clients) {
            client.close();
        }
    }

    @Test
    void aFloodOfFramesEndsTheConnection() throws Exception {
        try (StompTestClient client = scenario.connect(scenario.newPlayer())) {
            for (int i = 0; i < 60; i++) {
                client.send("UNSUBSCRIBE", Map.of("id", "none"), "");
            }

            assertRefused(client, "RATE_LIMITED", 429);
        }
    }

    @Test
    void aHugeMessageEndsTheConnection() throws Exception {
        try (StompTestClient client = scenario.connect(scenario.newPlayer())) {
            client.subscribe("1", "/topic/" + "x".repeat(20_000));

            assertThat(client.closeCode()).isEqualTo(TOO_BIG);
        }
    }

    @Test
    void aMalformedFrameIsRefusedWithoutInternalDetails() throws Exception {
        try (StompTestClient client = scenario.connect(scenario.newPlayer())) {
            client.send("INVENTED", Map.of(), "");

            assertRefused(client, "MALFORMED_REQUEST", 400);
        }
    }

    /** The server explains the refusal in the format of the REST errors and closes the connection. */
    private void assertRefused(StompTestClient client, String code, int status) throws Exception {
        Frame error = client.receive();
        assertThat(error.command()).isEqualTo("ERROR");
        assertThat(error.headers()).containsEntry("message", code)
                .containsEntry("content-type", "application/problem+json");
        assertThat(scenario.textOf(error.body(), "code")).isEqualTo(code);
        assertThat(error.body()).contains("\"status\":" + status).doesNotContain("Exception", "Channel", "org.");
        assertThat(client.closeCode()).isEqualTo(PROTOCOL_ERROR);
    }

    /** Runs now the expiration that Tomcat would do after 30 minutes. */
    private void expire(Login login) throws Exception {
        ManagerBase sessions = sessions();
        sessions.findSession(login.cookie().split("=", 2)[1]).setMaxInactiveInterval(1);
        TimeUnit.MILLISECONDS.sleep(1_100);
        sessions.processExpires();
    }

    private ManagerBase sessions() {
        Context context = (Context) ((TomcatWebServer) server.getWebServer()).getTomcat().getHost().findChildren()[0];
        return (ManagerBase) context.getManager();
    }

    private long subscribersOf(String destination) {
        return users.findSubscriptions(subscription -> subscription.getDestination().equals(destination)).size();
    }

    private static void waitFor(BooleanSupplier condition) throws InterruptedException {
        long limit = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("The condition was not reached");
            }
            TimeUnit.MILLISECONDS.sleep(10);
        }
    }

    private static String eventsOf(Table table) {
        return "/topic/matches/" + table.matchId() + "/events";
    }

    private static String framesOf(Table table) {
        return "/topic/matches/" + table.matchId() + "/frames";
    }
}

package br.com.discstrike.realtime.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.model.Side;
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
import br.com.discstrike.match.application.RoundReadyService;
import br.com.discstrike.match.application.ShotPlayback;
import br.com.discstrike.match.application.ShotRecovery;
import br.com.discstrike.match.application.ShotRepository;
import br.com.discstrike.match.application.ShotRunner;
import br.com.discstrike.match.application.ShotService;
import br.com.discstrike.match.domain.Departure;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.realtime.infrastructure.RealtimeScenario.Login;
import br.com.discstrike.realtime.infrastructure.RealtimeScenario.Table;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the players of a room and of a match receive through real sockets while the server runs the match. */
@RealtimeIntegrationTest
class MatchStreamsIT {

    /** From x = 125 mm, stops at the centre of the target after about two seconds. */
    private static final String TO_THE_CENTRE = "68.118";
    private static final String WEAKEST = "3";
    private static final String EVENTS = "events";
    private static final String FRAMES = "frames";

    @Autowired
    private RealtimeScenario scenario;
    @Autowired
    private RoomService rooms;
    @Autowired
    private MatchRepository matches;
    @Autowired
    private ShotService shotService;
    @Autowired
    private ShotRepository shots;
    @Autowired
    private ShotRunner runner;
    @Autowired
    private MatchCoordinator coordinator;
    @Autowired
    private AttendanceRepository attendances;
    @Autowired
    private DeadlinePolicy deadlines;
    @Autowired
    private TransactionOperations transaction;
    @Autowired
    private ApplicationEventPublisher publisher;
    @Autowired
    private SimpMessagingTemplate broker;
    @Autowired
    private SocketLifecycle sockets;
    @Autowired
    private SimpUserRegistry users;
    /** The one of the server, as precise as the database. */
    @Autowired
    private Clock clock;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper json;

    @Test
    void aShotIsShownLiveBetweenItsOfficialEvents() throws Exception {
        Table table = startMatch(PhysicsConfig.java1(), MatchRules.digital03());
        Login login = scenario.login(table.owner());
        try (StompTestClient owner = watch(table, table.owner()); StompTestClient guest = watch(table, table.guest())) {
            UUID shot = launch(table, Team.RED, TO_THE_CENTRE);
            List<JsonNode> seen = receiveUntil(owner, "TURN_STARTED");

            // One connection receives everything in the order in which it happened, across both topics.
            assertThat(typesOf(seen)).startsWith("SHOT_STARTED", "GAME_STATE_UPDATED")
                    .endsWith("GAME_STATE_UPDATED", "SHOT_SETTLED", "TURN_STARTED");
            List<JsonNode> frames = framesOf(seen);
            assertThat(seen).hasSize(frames.size() + 3);
            assertThat(typesOf(receiveUntil(guest, "TURN_STARTED")))
                    .startsWith("SHOT_STARTED").endsWith("SHOT_SETTLED", "TURN_STARTED");

            long previous = 0;
            for (JsonNode frame : frames) {
                assertThat(frame.propertyNames()).containsExactlyInAnyOrder("schemaVersion", "type", "matchId",
                        "shotId", "stateVersion", "frameSeq", "tick", "serverTime", "discs");
                assertThat(frame.get("matchId").asString()).isEqualTo(table.matchId().toString());
                assertThat(frame.get("shotId").asString()).isEqualTo(shot.toString());
                assertThat(frame.get("stateVersion").asLong()).isEqualTo(1);
                long frameSeq = frame.get("frameSeq").asLong();
                assertThat(frameSeq).isGreaterThan(previous);
                assertThat(frame.get("tick").asLong()).isEqualTo(frameSeq * 9);
                assertThat(frame.get("discs").size()).isEqualTo(1);
                previous = frameSeq;
            }
            JsonNode disc = frames.getFirst().get("discs").get(0);
            assertThat(disc.propertyNames()).containsExactlyInAnyOrder(
                    "id", "team", "xMm", "yMm", "vxMmPerSec", "vyMmPerSec", "angleDeg", "spinDegPerSec");
            // Millimetres: about 1.8 m/s for the time since the launch.
            assertThat(disc.get("xMm").asDouble()).isBetween(150.0, 700.0);
            assertThat(disc.get("vxMmPerSec").asDouble()).isBetween(1_000.0, 1_806.0);

            assertRealTime(frames);
            assertSameAsRest(eventsOf(seen), login, table, 3);
        }
    }

    /** The simulated time and the time of the server advance together, so the average rate is the one of the ticks. */
    private static void assertRealTime(List<JsonNode> frames) {
        JsonNode first = frames.getFirst();
        JsonNode last = frames.getLast();
        long ticks = last.get("tick").asLong() - first.get("tick").asLong();
        Duration simulated = Duration.ofNanos(ticks * 1_000_000_000L / 180);
        Duration real = Duration.between(Instant.parse(first.get("serverTime").asString()),
                Instant.parse(last.get("serverTime").asString()));
        assertThat(simulated).isGreaterThan(Duration.ofSeconds(1));
        assertThat(real).isCloseTo(simulated, Duration.ofMillis(100));
        assertThat(frames.size()).isLessThanOrEqualTo(Math.toIntExact(ticks / 9 + 1));
    }

    @Test
    void theSnapshotHasTheCurrentFrameDuringTheSimulation() throws Exception {
        Table table = startMatch(PhysicsConfig.java1(), MatchRules.digital03());
        Login login = scenario.login(table.guest());
        try (StompTestClient client = watch(table, table.guest())) {
            UUID shot = launch(table, Team.RED, TO_THE_CENTRE);
            JsonNode frame = receiveUntil(client, "GAME_STATE_UPDATED").getLast();

            JsonNode snapshot = scenario.get(login, pathOf(table));

            assertThat(snapshot.get("phase").asString()).isEqualTo("SIMULATING");
            assertThat(snapshot.get("shotId").asString()).isEqualTo(shot.toString());
            assertThat(snapshot.get("frameSeq").asLong()).isGreaterThanOrEqualTo(frame.get("frameSeq").asLong());
            assertThat(snapshot.get("discs").size()).isEqualTo(1);
            assertThat(snapshot.get("discs").get(0).get("xMm").asDouble())
                    .isGreaterThanOrEqualTo(frame.get("discs").get(0).get("xMm").asDouble());
            assertThat(snapshot.get("simulation").get("status").asString()).isEqualTo("RUNNING");
            assertThat(snapshot.get("simulation").get("checkpoint").get("discs").get(0).get("xMm").asDouble())
                    .isEqualTo(125);

            receiveUntil(client, "TURN_STARTED");
            JsonNode settled = scenario.get(login, pathOf(table));
            assertThat(settled.get("frameSeq").isNull()).isTrue();
            assertThat(settled.get("discs").size()).isEqualTo(1);
        }
    }

    @Test
    void voidedShotsAreToldWithTheRestoredTable() throws Exception {
        Table table = startMatch(withTickLimit(100), MatchRules.digital03());
        Login login = scenario.login(table.owner());
        try (StompTestClient client = watch(table, table.owner())) {
            UUID first = launch(table, Team.RED, TO_THE_CENTRE);
            List<JsonNode> seen = receiveUntil(client, "TURN_STARTED");

            List<JsonNode> events = new ArrayList<>(eventsOf(seen));
            assertThat(typesOf(events)).containsExactly("SHOT_STARTED", "SHOT_VOIDED", "TURN_STARTED");
            JsonNode voided = events.get(1).get("payload");
            assertThat(voided.get("shotId").asString()).isEqualTo(first.toString());
            assertThat(voided.get("reason").asString()).isEqualTo("PHYSICS_FAILURE");
            assertThat(voided.get("discs").isEmpty()).isTrue();

            UUID second = launch(table, Team.RED, TO_THE_CENTRE);
            seen = receiveUntil(client, "MATCH_FINISHED");

            // The numbering of the frames starts again, and the shot tells them apart.
            assertThat(framesOf(seen)).isNotEmpty().allSatisfy(frame ->
                    assertThat(frame.get("shotId").asString()).isEqualTo(second.toString()));
            assertThat(framesOf(seen).getFirst().get("frameSeq").asLong()).isLessThan(5);
            events.addAll(eventsOf(seen));
            assertThat(typesOf(events)).endsWith("SHOT_STARTED", "SHOT_VOIDED", "MATCH_FINISHED");
            assertSameAsRest(events, login, table, 3);
        }
    }

    /** One shot per team and two rounds, with the result of each shot applied at once. */
    @Test
    void everyEventOfAMatchArrivesInOrderAsTheRestApiTellsIt() throws Exception {
        MatchRules rules = shortRules();
        Table table = startMatch(PhysicsConfig.java1(), rules);
        Login login = scenario.login(table.guest());
        ShotRunner immediate = new ShotRunner(
                coordinator, shots, attendances, rules, clock, ShotPlayback.IMMEDIATE, Runnable::run);
        ShotService launches = new ShotService(coordinator, shots, attendances, immediate, rules, clock);
        RoundReadyService readiness = new RoundReadyService(coordinator, matches, attendances, rules, clock);
        try (StompTestClient client = watch(table, table.guest())) {
            launch(launches, table, Team.RED, WEAKEST);
            launch(launches, table, Team.BLUE, WEAKEST);
            launch(launches, table, Team.RED, TO_THE_CENTRE, "500");
            launch(launches, table, Team.BLUE, WEAKEST, "500");
            readiness.ready(table.matchId(), table.owner(), 1);
            readiness.ready(table.matchId(), table.guest(), 1);
            expireTurn(table, rules);
            launch(launches, table, Team.RED, TO_THE_CENTRE);

            List<JsonNode> events = receiveUntil(client, "MATCH_FINISHED");

            assertThat(typesOf(events)).containsExactly(
                    "SHOT_STARTED", "SHOT_SETTLED", "TURN_STARTED",
                    "SHOT_STARTED", "SHOT_SETTLED", "TIE_BREAK_STARTED", "TURN_STARTED",
                    "SHOT_STARTED", "SHOT_SETTLED", "TURN_STARTED",
                    "SHOT_STARTED", "SHOT_SETTLED", "ROUND_FINISHED",
                    "ROUND_READY_CHANGED", "ROUND_READY_CHANGED", "ROUND_STARTED", "TURN_STARTED",
                    "TURN_EXPIRED", "TURN_STARTED",
                    "SHOT_STARTED", "SHOT_SETTLED", "ROUND_FINISHED", "MATCH_FINISHED");
            assertSameAsRest(events, login, table, 3);
        }
    }

    /** The occupied sequences make the last write of a transaction fail. */
    @Test
    void whatIsRolledBackIsNeverTold() throws Exception {
        Table table = startMatch(PhysicsConfig.java1(), MatchRules.digital03());
        try (StompTestClient client = watch(table, table.owner())) {
            occupyEvent(table, 4);
            assertThatThrownBy(() -> launch(table, Team.RED, WEAKEST))
                    .isInstanceOf(DataIntegrityViolationException.class);
            freeEvent(table, 4);

            occupyEvent(table, 6);
            UUID shot = launch(table, Team.RED, WEAKEST);
            waitUntilNotSimulating(table);
            freeEvent(table, 6);
            broker.convertAndSend(topic(table, EVENTS), (Object) Map.of("type", "MARK"));

            List<JsonNode> seen = receiveUntil(client, "MARK");
            assertThat(typesOf(seen)).filteredOn(type -> !type.equals("GAME_STATE_UPDATED"))
                    .containsExactly("SHOT_STARTED", "MARK");

            // Recovered, the shot is not shown again.
            new ShotRecovery(shots, matches, coordinator, runner, PhysicsConfig.java1(),
                    Clock.offset(clock, Duration.ofSeconds(5)), publisher, Runnable::run)
                    .dispatchInterrupted();
            List<JsonNode> recovered = receiveUntil(client, "TURN_STARTED");
            assertThat(typesOf(recovered)).containsExactly("SHOT_SETTLED", "TURN_STARTED");
            assertThat(recovered.getFirst().get("payload").get("shotId").asString()).isEqualTo(shot.toString());
            assertThat(recovered.getFirst().get("eventSeq").asLong()).isEqualTo(5);
        }
    }

    @Test
    void aRoomChangeThatIsRolledBackIsNotTold() throws Exception {
        UUID owner = scenario.newPlayer();
        UUID room = rooms.create(owner, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        try (StompTestClient client = scenario.connect(owner)) {
            subscribe(client, roomTopic(room));

            transaction.executeWithoutResult(status -> {
                rooms.setReady(room, owner, true);
                status.setRollbackOnly();
            });
            rooms.setReady(room, owner, false);
            rooms.setReady(room, owner, true);

            JsonNode ready = receive(client);
            assertThat(ready.get("type").asString()).isEqualTo("READY_CHANGED");
            assertThat(ready.get("roomVersion").asLong()).isEqualTo(1);
            TimeUnit.MILLISECONDS.sleep(200);
            assertThat(client.hasNoFrame()).isTrue();
        }
    }

    @Test
    void aShotThatCannotBeRecoveredIsToldWithoutChangingTheMatch() throws Exception {
        Table table = startMatch(PhysicsConfig.java1(), MatchRules.digital03());
        ShotRunner lost = new ShotRunner(coordinator, shots, attendances, MatchRules.digital03(), clock,
                ShotPlayback.IMMEDIATE, _ -> { });
        try (StompTestClient client = watch(table, table.owner())) {
            UUID shot = launch(new ShotService(
                    coordinator, shots, attendances, lost, MatchRules.digital03(), clock), table, Team.RED, WEAKEST);

            new ShotRecovery(shots, matches, coordinator, runner, withTickLimit(100),
                    Clock.offset(clock, Duration.ofSeconds(5)), publisher, Runnable::run).dispatchInterrupted();

            List<JsonNode> seen = receiveUntil(client, "MATCH_RECOVERING");
            assertThat(typesOf(seen)).containsExactly("SHOT_STARTED", "MATCH_RECOVERING");
            assertNotice(seen.getLast(), table);
            assertThat(seen.getLast().get("payload")).isEqualTo(json.readTree(
                    "{\"shotId\": \"" + shot + "\", \"status\": \"FAILED_RECOVERY\"}"));
            assertThat(current(table).lastEventSeq()).isEqualTo(4);
        }
    }

    @Test
    void theOpponentIsToldOnlyWhenAnAbsenceStartsAndEnds() throws Exception {
        Table table = startMatch(PhysicsConfig.java1(), MatchRules.digital03());
        try (StompTestClient guest = watch(table, table.guest())) {
            // The first arrival ends no absence, and is not told.
            watch(table, table.owner()).close();
            JsonNode left = receive(guest);
            Instant since = scenario.awaySince(table, table.owner()).orElseThrow();
            StompTestClient back = watch(table, table.owner());
            JsonNode returned = receive(guest);
            back.close();

            assertNotice(left, table);
            assertThat(left.get("type").asString()).isEqualTo("PLAYER_DISCONNECTED");
            assertThat(left.get("payload").propertyNames()).containsExactlyInAnyOrder("playerId", "graceDeadlineAt");
            assertThat(left.get("payload").get("playerId").asString()).isEqualTo(table.owner().toString());
            assertThat(Instant.parse(left.get("payload").get("graceDeadlineAt").asString()))
                    .isEqualTo(since.plusSeconds(60));
            assertNotice(returned, table);
            assertThat(returned.get("type").asString()).isEqualTo("PLAYER_RECONNECTED");
            assertThat(returned.get("payload")).isEqualTo(
                    json.readTree("{\"playerId\": \"" + table.owner() + "\"}"));
        }
    }

    @Test
    void theRoomTellsItsChangesAndTheMatchThatStarted() throws Exception {
        UUID owner = scenario.newPlayer();
        UUID guest = scenario.newPlayer();
        UUID room = rooms.create(owner, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        try (StompTestClient ownerClient = scenario.connect(owner); StompTestClient client = scenario.connect(guest)) {
            subscribe(ownerClient, roomTopic(room));
            rooms.join(room, guest, Optional.empty());
            rooms.join(room, guest, Optional.empty());
            JsonNode joined = receive(ownerClient);
            assertThat(joined.propertyNames()).containsExactlyInAnyOrder(
                    "schemaVersion", "type", "roomId", "roomVersion", "serverTime", "payload");
            assertThat(joined.get("type").asString()).isEqualTo("PLAYER_JOINED");
            assertThat(joined.get("roomId").asString()).isEqualTo(room.toString());
            assertThat(joined.get("payload")).isEqualTo(json.readTree("""
                    {"member": {"playerId": "%2$s", "seat": 2, "ready": false}, "status": "OPEN",
                     "ownerPlayerId": "%1$s", "members": [{"playerId": "%1$s", "seat": 1, "ready": false},
                     {"playerId": "%2$s", "seat": 2, "ready": false}]}""".formatted(owner, guest)));

            subscribe(client, roomTopic(room));
            rooms.setReady(room, owner, true);
            // Repeated, it changes nothing and is not told.
            rooms.setReady(room, owner, true);
            rooms.setReady(room, guest, true);
            Match match = startIn(room, owner, PhysicsConfig.java1(), MatchRules.digital03());
            List<JsonNode> seen = receiveUntil(client, "MATCH_STARTED");

            assertThat(typesOf(seen)).containsExactly("READY_CHANGED", "READY_CHANGED", "MATCH_STARTED");
            assertThat(seen.get(1).get("roomVersion").asLong()).isGreaterThan(seen.get(0).get("roomVersion").asLong());
            // The same event of the match, and the way for the guest to find it.
            JsonNode started = seen.getLast();
            assertThat(started.get("matchId").asString()).isEqualTo(match.id().toString());
            assertThat(started).isEqualTo(scenario.get(
                    scenario.login(guest), "/api/v1/matches/" + match.id() + "/events").get("items").get(0));

            coordinator.coordinate(match.id(), current -> Optional.of(current.end(
                    new Departure.Resignation(Team.BLUE, clock.instant()),
                    MatchRules.digital03(), clock.instant())));
            JsonNode reopened = receive(client);
            assertThat(reopened.get("type").asString()).isEqualTo("READY_CHANGED");
            assertThat(reopened.get("payload").get("member").isNull()).isTrue();
            assertThat(reopened.get("payload").get("status").asString()).isEqualTo("OPEN");
            assertThat(reopened.get("payload").get("members")).allSatisfy(member ->
                    assertThat(member.get("ready").asBoolean()).isFalse());

            rooms.leave(room, owner);
            JsonNode left = receive(client);
            assertThat(left.get("type").asString()).isEqualTo("PLAYER_LEFT");
            assertThat(left.get("payload").get("member").get("playerId").asString()).isEqualTo(owner.toString());
            assertThat(left.get("payload").get("ownerPlayerId").asString()).isEqualTo(guest.toString());
            assertThat(left.get("payload").get("members").size()).isEqualTo(1);
        }
    }

    /** Its connection is stuck for the whole shot and only then goes on. */
    @Test
    void aSlowClientDelaysNobodyAndLosesOnlyFrames() throws Exception {
        Table table = startMatch(PhysicsConfig.java1(), MatchRules.digital03());
        StompTestClient slow = watch(table, table.guest());
        try (slow; StompTestClient client = watch(table, table.owner())) {
            String notifications = "/user/queue/notifications";
            subscribe(slow, notifications);
            slow.stopReading();
            fillTheNetworkOf(table.guest());

            launch(table, Team.RED, TO_THE_CENTRE);
            List<JsonNode> seen = receiveUntil(client, "TURN_STARTED");

            assertThat(typesOf(eventsOf(seen))).containsExactly("SHOT_STARTED", "SHOT_SETTLED", "TURN_STARTED");
            assertRealTime(framesOf(seen));
            assertThat(framesOf(seen)).hasSizeGreaterThan(20);

            slow.resumeReading();
            List<JsonNode> late = receiveUntil(slow, "TURN_STARTED");
            assertThat(typesOf(late)).filteredOn(type -> !type.equals("FILLER"))
                    .containsExactly("SHOT_STARTED", "SHOT_SETTLED", "TURN_STARTED");
        }
    }

    /** Sends until one message stays half written; the next ones would only use the small buffer of the server. */
    private void fillTheNetworkOf(UUID player) throws InterruptedException {
        String socket = users.getUser(player.toString()).getSessions().iterator().next().getId();
        Map<String, String> filler = Map.of("type", "FILLER", "data", "x".repeat(200_000));
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        long stuckSince = System.nanoTime();
        while (System.nanoTime() - stuckSince < TimeUnit.MILLISECONDS.toNanos(500)) {
            assertThat(System.nanoTime()).as("the network never filled").isLessThan(limit);
            if (!sockets.isWriting(socket)) {
                broker.convertAndSendToUser(player.toString(), "/queue/notifications", filler);
                stuckSince = System.nanoTime();
            }
            TimeUnit.MILLISECONDS.sleep(5);
        }
    }

    private static void assertNotice(JsonNode notice, Table table) {
        assertThat(notice.propertyNames())
                .containsExactlyInAnyOrder("schemaVersion", "type", "matchId", "serverTime", "payload");
        assertThat(notice.get("matchId").asString()).isEqualTo(table.matchId().toString());
    }

    private void assertSameAsRest(List<JsonNode> events, Login login, Table table, long afterSeq) throws Exception {
        JsonNode items = scenario.get(login, pathOf(table) + "/events?afterSeq=" + afterSeq).get("items");
        assertThat(events).isEqualTo(items.valueStream().toList());
    }

    /** Red, the owner, always starts, and plays on the left in the first round. */
    private Table startMatch(PhysicsConfig physics, MatchRules rules) {
        UUID owner = scenario.newPlayer();
        UUID guest = scenario.newPlayer();
        UUID room = rooms.create(owner, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, guest, Optional.empty());
        rooms.setReady(room, owner, true);
        rooms.setReady(room, guest, true);
        return new Table(room, startIn(room, owner, physics, rules).id(), owner, guest);
    }

    private Match startIn(UUID room, UUID owner, PhysicsConfig physics, MatchRules rules) {
        MatchService starting = new MatchService(rooms, matches, new MatchEngine(physics, rules), rules, physics,
                () -> Team.RED, clock);
        return transaction.execute(_ -> starting.start(room, owner));
    }

    private UUID launch(Table table, Team team, String power) {
        return launch(shotService, table, team, power);
    }

    private UUID launch(ShotService service, Table table, Team team, String power) {
        return launch(service, table, team, power, "635");
    }

    private UUID launch(ShotService service, Table table, Team team, String power, String y) {
        Match match = current(table);
        boolean left = (match.state().round().redSide() == Side.LEFT) == (team == Team.RED);
        return service.launch(table.matchId(), match.playerOf(team), new LaunchRequest(UUID.randomUUID(),
                match.stateVersion(), new BigDecimal(left ? "125" : "2415"), new BigDecimal(y), BigDecimal.ZERO,
                new BigDecimal(power), BigDecimal.ZERO)).shotId();
    }

    private void expireTurn(Table table, MatchRules rules) {
        Clock later = Clock.offset(clock, Match.TURN_TIME.plusSeconds(1));
        new MatchDeadlines(matches, coordinator, new DeadlinePolicy(shots, attendances, rules), later, Runnable::run)
                .expire(current(table).deadline().orElseThrow());
    }

    private Match current(Table table) {
        return transaction.execute(_ -> matches.findById(table.matchId()).orElseThrow());
    }

    private void occupyEvent(Table table, int eventSeq) {
        jdbc.update("""
                insert into match_event (id, match_id, event_seq, state_version, event_type, payload)
                values (gen_random_uuid(), ?, ?, 0, 'TURN_STARTED', '{}')""", table.matchId(), eventSeq);
    }

    private void freeEvent(Table table, int eventSeq) {
        jdbc.update("delete from match_event where match_id = ? and event_seq = ?", table.matchId(), eventSeq);
    }

    private void waitUntilNotSimulating(Table table) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (runner.isSimulating(table.matchId())) {
            assertThat(System.nanoTime()).as("the simulation never ended").isLessThan(limit);
            TimeUnit.MILLISECONDS.sleep(10);
        }
    }

    private StompTestClient watch(Table table, UUID player) throws Exception {
        StompTestClient client = scenario.connect(player);
        subscribe(client, topic(table, EVENTS));
        subscribe(client, topic(table, FRAMES));
        return client;
    }

    private void subscribe(StompTestClient client, String destination) throws InterruptedException {
        long before = subscribersOf(destination);
        client.subscribe(destination, destination);
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (subscribersOf(destination) == before) {
            assertThat(System.nanoTime()).as("not subscribed to %s", destination).isLessThan(limit);
            TimeUnit.MILLISECONDS.sleep(10);
        }
    }

    private long subscribersOf(String destination) {
        return users.findSubscriptions(subscription -> subscription.getDestination().equals(destination)).size();
    }

    private JsonNode receive(StompTestClient client) throws InterruptedException {
        StompTestClient.Frame message = client.receive();
        assertThat(message.command()).isEqualTo("MESSAGE");
        return json.readTree(message.body());
    }

    private List<JsonNode> receiveUntil(StompTestClient client, String type) throws InterruptedException {
        List<JsonNode> received = new ArrayList<>();
        do {
            received.add(receive(client));
        } while (!received.getLast().get("type").asString().equals(type));
        return received;
    }

    private static List<String> typesOf(List<JsonNode> messages) {
        return messages.stream().map(message -> message.get("type").asString()).toList();
    }

    private static List<JsonNode> framesOf(List<JsonNode> messages) {
        return messages.stream().filter(MatchStreamsIT::isFrame).toList();
    }

    private static List<JsonNode> eventsOf(List<JsonNode> messages) {
        return messages.stream().filter(message -> !isFrame(message)).toList();
    }

    private static boolean isFrame(JsonNode message) {
        return message.get("type").asString().equals("GAME_STATE_UPDATED");
    }

    private static String topic(Table table, String kind) {
        return "/topic/matches/" + table.matchId() + "/" + kind;
    }

    private static String roomTopic(UUID room) {
        return "/topic/rooms/" + room + "/events";
    }

    private static String pathOf(Table table) {
        return "/api/v1/matches/" + table.matchId();
    }

    /** One attempt per team and two rounds to win. */
    private static MatchRules shortRules() {
        MatchRules official = MatchRules.digital03();
        return new MatchRules("test", official.table(), official.launchLimits(), 1, 2);
    }

    private static PhysicsConfig withTickLimit(int maxTicks) {
        PhysicsConfig official = PhysicsConfig.java1();
        return new PhysicsConfig("test", official.ticksPerSecond(), official.solverPasses(),
                official.linearDeceleration(), official.angularDeceleration(), official.wallRestitution(),
                official.discRestitution(), official.contactFriction(), official.maxLaunchSpeed(),
                official.restSpeed(), official.restSpin(), official.settleTicks(), maxTicks);
    }
}

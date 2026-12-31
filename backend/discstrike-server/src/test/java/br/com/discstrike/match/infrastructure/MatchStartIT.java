package br.com.discstrike.match.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.com.discstrike.auth.infrastructure.TestSession;
import br.com.discstrike.engine.match.LaunchOutcome;
import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.match.ShotOutcome;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.rules.LaunchCommand;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomRefusal;
import br.com.discstrike.lobby.domain.RoomRefusedException;
import br.com.discstrike.lobby.domain.RoomStatus;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.application.MatchService;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ServerIntegrationTest
class MatchStartIT {

    private static final String DONE = "DONE";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private RoomService rooms;
    @Autowired
    private MatchService matches;
    @Autowired
    private PlayerService players;
    @Autowired
    private MatchEngine engine;
    @Autowired
    private JsonMapper json;
    @Autowired
    private JdbcTemplate jdbc;

    private UUID owner;
    private UUID guest;
    private UUID room;

    @BeforeEach
    void fillTheRoom() {
        owner = newPlayer("Ana");
        guest = newPlayer("Bia");
        room = rooms.create(owner, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, guest, Optional.empty());
    }

    @Test
    void startsInAimingWithTwoPlayersAndADeadline() throws Exception {
        bothReady();

        String body = start(owner).andExpect(status().isCreated())
                .andExpect(jsonPath("$.phase").value("AIMING"))
                .andExpect(jsonPath("$.rulesetVersion").value("digital-0.3"))
                .andExpect(jsonPath("$.physicsVersion").value("java-1"))
                .andExpect(jsonPath("$.stateVersion").value(0))
                .andExpect(jsonPath("$.lastEventSeq").value(3))
                .andExpect(jsonPath("$.roundNumber").value(1))
                .andExpect(jsonPath("$.redSide").value("LEFT"))
                .andExpect(jsonPath("$.shotLimitPerTeam").value(8))
                .andExpect(jsonPath("$.score.RED").value(0))
                .andExpect(jsonPath("$.score.BLUE").value(0))
                .andExpect(jsonPath("$.discs").isEmpty())
                .andExpect(jsonPath("$.players.length()").value(2))
                .andExpect(jsonPath("$.players[0].playerId").value(owner.toString()))
                .andExpect(jsonPath("$.players[0].displayName").value("Ana"))
                .andExpect(jsonPath("$.players[0].team").value("RED"))
                .andExpect(jsonPath("$.players[1].playerId").value(guest.toString()))
                .andExpect(jsonPath("$.players[1].team").value("BLUE"))
                .andReturn().getResponse().getContentAsString();

        String matchId = JsonPath.read(body, "$.matchId");
        Map<String, Object> stored = jdbc.queryForMap("select * from match where id = ?::uuid", matchId);
        assertThat(stored).containsEntry("room_id", room).containsEntry("status", "AIMING")
                .containsEntry("starter_team", JsonPath.read(body, "$.turnTeam"))
                .containsEntry("current_team", JsonPath.read(body, "$.turnTeam"));
        assertThat(jdbc.queryForObject("select deadline_at - started_at = interval '45 seconds' from match where id = ?::uuid",
                Boolean.class, matchId)).isTrue();
        Instant serverTime = Instant.parse(JsonPath.read(body, "$.serverTime"));
        Instant deadline = Instant.parse(JsonPath.read(body, "$.deadlineAt"));
        assertThat(Duration.between(serverTime, deadline)).isBetween(Duration.ofSeconds(30), Duration.ofSeconds(45));
        assertThat(roomStatus()).isEqualTo(RoomStatus.IN_MATCH.name());
    }

    @Test
    void theLocationPointsToTheMatch() throws Exception {
        bothReady();

        ResultActions started = start(owner).andExpect(header().exists("Location"));

        String matchId = JsonPath.read(started.andReturn().getResponse().getContentAsString(), "$.matchId");
        started.andExpect(header().string("Location", "/api/v1/matches/" + matchId));
    }

    @Test
    void theInitialCheckpointRestoresTheMatch() {
        bothReady();

        Match match = matches.start(room, owner);

        String stored = jdbc.queryForObject("""
                select state::text from match_checkpoint
                where match_id = ? and state_version = 0 and last_event_seq = 3 and last_settled_shot_id is null""",
                String.class, match.id());
        assertThat(json.readValue(stored, CheckpointDocument.class)).isEqualTo(CheckpointDocument.of(match.state()));
        String team = match.starter().name();
        // The exact format is a contract: matches in progress must survive an update of the server.
        assertThat(json.readTree(stored)).isEqualTo(json.readTree("""
                {"schemaVersion": 1, "lengthUnit": "cm", "angleUnit": "rad", "timeUnit": "s",
                 "state": {"phase": "AIMING", "roundWins": {"red": 0, "blue": 0}, "readyTeams": [],
                    "winner": null, "endReason": null,
                    "round": {"number": 1, "starter": "%s", "redSide": "LEFT", "turn": "%s",
                        "shotsUsed": {"red": 0, "blue": 0}, "shotLimit": 8, "discs": [],
                        "score": {"red": 0, "blue": 0}, "launchedDisc": null, "retryingShot": false}}}"""
                .formatted(team, team)));
    }

    @Test
    void theFrozenPhysicsCanBeReadBack() {
        bothReady();

        UUID match = matches.start(room, owner).id();

        String stored = jdbc.queryForObject("select physics_config::text from match where id = ?", String.class, match);
        assertThat(json.readValue(stored, PhysicsDocument.class)).isEqualTo(PhysicsDocument.of(PhysicsConfig.java1()));
        assertThat(json.readTree(stored).get("config").propertyNames()).containsExactlyInAnyOrder(
                "version", "ticksPerSecond", "solverPasses", "linearDeceleration", "angularDeceleration",
                "wallRestitution", "discRestitution", "contactFriction", "maxLaunchSpeed", "restSpeed", "restSpin",
                "settleTicks", "maxTicks");
    }

    @Test
    void theCheckpointFormatKeepsDiscsExactly() {
        LaunchCommand first = new LaunchCommand(new UUID(0, 1), Team.RED, 125, 635, 3.7, 68, 41);
        MatchState simulating = ((LaunchOutcome.Accepted) engine.launch(engine.start(Team.RED), first)).state();
        ShotSimulation simulation = engine.simulate(simulating);
        simulation.runToEnd();
        ShotOutcome settled = engine.settle(simulating, simulation);

        assertThat(settled.state().round().discs()).hasSize(1);
        assertThat(throughTheDatabase(settled.state())).isEqualTo(settled.state());
        assertThat(throughTheDatabase(simulating)).isEqualTo(simulating);
    }

    @Test
    void recordsTheEventsInOrder() {
        bothReady();

        Match match = matches.start(room, owner);

        List<Map<String, Object>> events = jdbc.queryForList("""
                select event_seq, state_version, schema_version, event_type, payload::text as payload
                from match_event where match_id = ? order by event_seq""", match.id());
        assertThat(events).extracting(event -> event.get("event_type"))
                .containsExactly("MATCH_STARTED", "ROUND_STARTED", "TURN_STARTED");
        assertThat(events).extracting(event -> event.get("event_seq")).containsExactly(1L, 2L, 3L);
        assertThat(events).allSatisfy(event -> assertThat(event).containsEntry("state_version", 0L));
        JsonNode started = json.readTree((String) events.get(0).get("payload"));
        assertThat(started.get("matchId").asString()).isEqualTo(match.id().toString());
        assertThat(started.get("players").size()).isEqualTo(2);
        assertThat(started.toString()).doesNotContain("displayName", "Ana", "Bia");
        assertThat(json.readTree((String) events.get(1).get("payload"))).isEqualTo(json.readTree(
                "{\"number\": 1, \"redSide\": \"LEFT\", \"starterTeam\": \"%s\"}".formatted(match.starter())));
        JsonNode turn = json.readTree((String) events.get(2).get("payload"));
        assertThat(turn.get("team").asString()).isEqualTo(match.starter().name());
        assertThat(turn.get("playerId").asString())
                .isEqualTo((match.starter() == Team.RED ? owner : guest).toString());
        assertThat(Instant.parse(turn.get("deadlineAt").asString())).isEqualTo(match.deadlineAt().orElseThrow());
        assertThat(turn.get("shotLimitPerTeam").asInt()).isEqualTo(8);
    }

    @Test
    void theFirstSeatIsRedEvenWhenItIsNotTheOwner() {
        rooms.leave(room, owner);
        rooms.join(room, owner, Optional.empty());
        bothReady();

        Match match = matches.start(room, guest);

        assertThat(jdbc.queryForObject("select player_id from match_player where match_id = ? and team = 'RED'",
                UUID.class, match.id())).isEqualTo(owner);
    }

    @Test
    void refusesWhoCannotStart() throws Exception {
        rooms.setReady(room, owner, true);
        start(owner).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAYERS_NOT_READY"));

        rooms.setReady(room, guest, true);
        UUID stranger = newPlayer("Caio");
        start(guest).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_ROOM_OWNER"));
        start(stranger).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_A_ROOM_MEMBER"));
        mockMvc.perform(post(path(room))).andExpect(status().isForbidden());
        mockMvc.perform(post(path(room)).with(csrf())).andExpect(status().isUnauthorized());
        mockMvc.perform(post(path(room)).with(TestSession.of(owner))).andExpect(status().isForbidden());

        assertThat(matchesInRoom()).isZero();
        assertThat(roomStatus()).isEqualTo(RoomStatus.OPEN.name());
    }

    @Test
    void aPrivateRoomIsHiddenFromStrangers() throws Exception {
        UUID stranger = newPlayer("Caio");
        UUID hidden = rooms.create(newPlayer("Davi"), new RoomName("Sala"), RoomVisibility.PRIVATE).room().id();

        for (UUID target : List.of(hidden, UUID.randomUUID())) {
            mockMvc.perform(post(path(target)).with(TestSession.of(stranger)).with(csrf()))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ROOM_NOT_FOUND"));
        }
    }

    @RepeatedTest(10)
    void simultaneousRequestsStartOneMatch() throws Exception {
        bothReady();

        List<String> results = inParallel(Collections.nCopies(6, () -> matches.start(room, owner)));

        assertThat(results).containsOnlyOnce(DONE).filteredOn(result -> !DONE.equals(result))
                .containsOnly(RoomRefusal.IN_MATCH.name());
        assertThat(matchesInRoom()).isEqualTo(1);
    }

    @RepeatedTest(10)
    void leavingWhileTheMatchStartsNeverLeavesAnEmptySeat() throws Exception {
        bothReady();

        List<String> results = inParallel(List.of(() -> matches.start(room, owner), () -> rooms.leave(room, guest)));

        assertThat(results).isIn(
                List.of(DONE, RoomRefusal.IN_MATCH.name()), List.of(RoomRefusal.PLAYERS_NOT_READY.name(), DONE));
        assertThat(matchesInRoom()).isEqualTo(DONE.equals(results.get(0)) ? 1 : 0);
    }

    /** Runs all actions at the same instant; each result is DONE or the refusal. */
    private static List<String> inParallel(List<Runnable> actions) throws Exception {
        CountDownLatch ready = new CountDownLatch(actions.size());
        List<String> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(actions.size())) {
            List<Future<String>> pending = new ArrayList<>();
            for (Runnable action : actions) {
                pending.add(executor.submit(() -> {
                    ready.countDown();
                    ready.await();
                    try {
                        action.run();
                        return DONE;
                    } catch (RoomRefusedException exception) {
                        return exception.refusal().name();
                    }
                }));
            }
            for (Future<String> result : pending) {
                results.add(result.get());
            }
        }
        return results;
    }

    @Test
    void aFailureLeavesTheRoomOpen() {
        bothReady();
        jdbc.update("""
                insert into match (id, room_id, status, ruleset_version, physics_version, physics_config, starter_team,
                    current_team, deadline_at)
                values (gen_random_uuid(), ?, 'AIMING', 'digital-0.3', 'java-1', '{}', 'RED', 'RED', now())""", room);

        assertThatThrownBy(() -> matches.start(room, owner)).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(roomStatus()).isEqualTo(RoomStatus.OPEN.name());
        assertThat(matchesInRoom()).isEqualTo(1);
    }

    private MatchState throughTheDatabase(MatchState state) {
        String stored = jdbc.queryForObject("select ?::jsonb::text", String.class,
                json.writeValueAsString(CheckpointDocument.of(state)));
        return json.readValue(stored, CheckpointDocument.class).state();
    }

    private void bothReady() {
        rooms.setReady(room, owner, true);
        rooms.setReady(room, guest, true);
    }

    private ResultActions start(UUID player) throws Exception {
        return mockMvc.perform(post(path(room)).with(TestSession.of(player)).with(csrf()));
    }

    private static String path(UUID roomId) {
        return "/api/v1/rooms/" + roomId + "/start";
    }

    private Integer matchesInRoom() {
        return jdbc.queryForObject("select count(*) from match where room_id = ?", Integer.class, room);
    }

    private String roomStatus() {
        return jdbc.queryForObject("select status from room where id = ?", String.class, room);
    }

    private UUID newPlayer(String name) {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), name).id();
    }
}

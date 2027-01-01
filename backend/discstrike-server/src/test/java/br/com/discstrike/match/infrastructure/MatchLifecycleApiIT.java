package br.com.discstrike.match.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import br.com.discstrike.auth.infrastructure.TestSession;
import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.match.RoundState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.application.MatchCoordinator;
import br.com.discstrike.match.application.MatchRepository;
import br.com.discstrike.match.application.MatchService;
import br.com.discstrike.match.application.ShotRunner;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchEvent;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Readiness and resignation through the API. Session and CSRF of every route are checked by ApiContractIT. */
@ServerIntegrationTest
class MatchLifecycleApiIT {

    private static final String FIRST_ROUND = "{\"roundNumber\": 1}";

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
    private MatchEngine engine;
    @Autowired
    private MatchRules rules;
    @Autowired
    private PhysicsConfig physics;
    @Autowired
    private TransactionOperations transaction;
    @Autowired
    private JsonMapper json;

    /** Keeps an accepted shot in simulation. */
    @MockitoBean
    private ShotRunner runner;

    private UUID red;
    private UUID blue;
    private Match match;

    private record Answer(int status, JsonNode body) {}

    @BeforeEach
    void startAMatch() {
        red = newPlayer();
        blue = newPlayer();
        UUID room = rooms.create(red, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, blue, Optional.empty());
        rooms.setReady(room, red, true);
        rooms.setReady(room, blue, true);
        MatchService starting =
                new MatchService(rooms, matches, engine, rules, physics, () -> Team.RED, Clock.systemUTC());
        match = matches.findById(transaction.execute(_ -> starting.start(room, red)).id()).orElseThrow();
    }

    @Test
    void readinessAnswersTheCurrentStateAndCanBeRepeated() throws Exception {
        Instant intervalEnd = startTheInterval();

        Answer one = ready(red, FIRST_ROUND);
        Answer repeated = ready(red, FIRST_ROUND);

        assertThat(List.of(one.status(), repeated.status())).containsOnly(200);
        assertThat(one.body().propertyNames()).containsExactlyInAnyOrder("matchId", "stateVersion", "lastEventSeq",
                "phase", "roundNumber", "roundReady", "serverTime", "deadlineAt", "winnerTeam", "endReason");
        assertThat(one.body().get("phase").asString()).isEqualTo("ROUND_INTERVAL");
        assertThat(one.body().get("roundReady")).isEqualTo(json.readTree("{\"RED\": true, \"BLUE\": false}"));
        assertThat(Instant.parse(one.body().get("deadlineAt").asString())).isEqualTo(intervalEnd);
        assertThat(one.body().get("winnerTeam").isNull()).isTrue();
        assertThat(repeated.body().get("stateVersion")).isEqualTo(one.body().get("stateVersion"));

        Answer both = ready(blue, FIRST_ROUND);

        assertThat(both.status()).isEqualTo(200);
        assertThat(both.body().get("phase").asString()).isEqualTo("AIMING");
        assertThat(both.body().get("roundNumber").asInt()).isEqualTo(2);
        assertThat(both.body().get("roundReady").isNull()).isTrue();
        assertThat(ready(blue, FIRST_ROUND).status()).isEqualTo(200);
    }

    @Test
    void readinessIsRefusedOutsideTheIntervalAndForAnotherRound() throws Exception {
        assertRefused(ready(red, FIRST_ROUND), 409, "MATCH_NOT_IN_INTERVAL", 0);
        startTheInterval();
        assertRefused(ready(red, "{\"roundNumber\": 2}"), 409, "STALE_MATCH_STATE", 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", "{}", "{\"roundNumber\": null}", "{\"roundNumber\": \"1\"}", "{\"roundNumber\": 1.5}",
        "{\"roundNumber\": 0}", "{\"roundNumber\": 6}", "{\"roundNumber\": 65537}",
        "{\"roundNumber\": 1, \"team\": \"BLUE\"}",
    })
    void aMalformedReadinessIsRefused(String body) throws Exception {
        startTheInterval();

        Answer answer = ready(red, body);

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.body().get("code").asString()).isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    void aStrangerSeesNoMatch() throws Exception {
        UUID stranger = newPlayer();

        for (Answer answer : List.of(ready(stranger, FIRST_ROUND), resign(stranger))) {
            assertThat(answer.status()).isEqualTo(404);
            assertThat(answer.body().get("code").asString()).isEqualTo("MATCH_NOT_FOUND");
        }
        assertThat(matches.findById(match.id())).contains(match);
    }

    @Test
    void aResignationAnswersTheResultAndCanBeRepeated() throws Exception {
        Answer first = resign(red);
        Answer repeated = resign(red);

        assertThat(List.of(first.status(), repeated.status(), resign(blue).status())).containsOnly(200);
        for (Answer answer : List.of(first, repeated)) {
            assertThat(answer.body().get("phase").asString()).isEqualTo("ABANDONED");
            assertThat(answer.body().get("winnerTeam").asString()).isEqualTo("BLUE");
            assertThat(answer.body().get("endReason").asString()).isEqualTo("RESIGNED");
            assertThat(answer.body().get("deadlineAt").isNull()).isTrue();
            assertThat(answer.body().get("stateVersion").asLong()).isEqualTo(1);
        }
    }

    @Test
    void aResignationDuringASimulationIsAcceptedForLater() throws Exception {
        String launch = """
                {"commandId": "%s", "expectedStateVersion": 0, "position": {"xMm": 125, "yMm": 635},
                 "angleDeg": 0, "powerPct": 3, "spinDegPerSec": 0}""".formatted(UUID.randomUUID());
        assertThat(send(red, post("/api/v1/matches/" + match.id() + "/shots"), launch).status()).isEqualTo(202);

        for (Answer answer : List.of(resign(blue), resign(blue))) {
            assertThat(answer.status()).isEqualTo(202);
            assertThat(answer.body().get("phase").asString()).isEqualTo("SIMULATING");
            assertThat(answer.body().get("endReason").isNull()).isTrue();
        }
    }

    /** Skips to the interval after a round won by red. */
    private Instant startTheInterval() {
        Instant end = Instant.now().truncatedTo(ChronoUnit.MICROS).plus(Match.INTERVAL_TIME);
        coordinator.coordinate(match.id(), current -> {
            RoundState round = current.state().round();
            TeamTally score = new TeamTally(5, 0);
            RoundState finished = new RoundState(round.number(), round.starter(), round.redSide(), round.turn(),
                    round.shotsUsed(), round.shotLimit(), round.discs(), score, Optional.empty(), false);
            MatchState interval = new MatchState(MatchPhase.ROUND_INTERVAL, finished, new TeamTally(1, 0),
                    Set.of(), Optional.empty(), Optional.empty());
            return Optional.of(current.advance(interval, Optional.of(end), List.of(new MatchEvent.RoundFinished(
                    Team.RED, score, interval.roundWins(), Optional.of(end))), end.minus(Match.INTERVAL_TIME)));
        });
        return end;
    }

    private Answer ready(UUID player, String body) throws Exception {
        return send(player, put("/api/v1/matches/" + match.id() + "/round-ready"), body);
    }

    private Answer resign(UUID player) throws Exception {
        return send(player, post("/api/v1/matches/" + match.id() + "/resign"), "");
    }

    private Answer send(UUID player, MockHttpServletRequestBuilder request, String body) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON)
                .content(body).with(TestSession.of(player)).with(csrf())).andReturn().getResponse();
        return new Answer(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    private static void assertRefused(Answer answer, int status, String code, long currentVersion) {
        assertThat(answer.status()).isEqualTo(status);
        assertThat(answer.body().get("code").asString()).isEqualTo(code);
        assertThat(answer.body().get("currentStateVersion").asLong()).isEqualTo(currentVersion);
    }

    private UUID newPlayer() {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), "Ana").id();
    }
}

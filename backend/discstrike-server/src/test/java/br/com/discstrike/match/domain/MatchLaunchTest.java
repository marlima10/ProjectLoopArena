package br.com.discstrike.match.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.match.RoundState;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class MatchLaunchTest {

    private static final UUID RED_PLAYER = new UUID(0, 1);
    private static final UUID SHOT = new UUID(0, 40);
    private static final UUID DISC = new UUID(0, 50);
    private static final UUID COMMAND = new UUID(0, 60);
    private static final Instant START = Instant.parse("2026-12-31T12:00:00Z");
    private static final Instant NOW = START.plusSeconds(10);
    private static final Instant DEADLINE = START.plusSeconds(45);

    private final MatchEngine engine = new MatchEngine(PhysicsConfig.java1(), MatchRules.digital03());
    private final Match match = Match.start(new UUID(0, 20), new UUID(0, 10), "digital-0.3", PhysicsConfig.java1(),
            List.of(new MatchPlayer(RED_PLAYER, Team.RED), new MatchPlayer(new UUID(0, 2), Team.BLUE)),
            engine.start(Team.RED), START).match();

    @Test
    void anAcceptedLaunchStartsTheSimulationWithoutADeadline() {
        LaunchRequest request = request(0, "125", "635", "0", "68.5", "0");

        AcceptedLaunch accepted = match.launch(request, Team.RED, SHOT, DISC, engine, NOW);

        Match simulating = accepted.transition().match();
        assertThat(simulating.state().phase()).isEqualTo(MatchPhase.SIMULATING);
        assertThat(simulating.stateVersion()).isEqualTo(1);
        assertThat(simulating.deadlineAt()).isEmpty();
        DiscState disc = simulating.state().round().launchedDisc().orElseThrow();
        assertThat(disc.id()).isEqualTo(DISC);
        assertThat(disc.x()).isEqualTo(12.5);
        assertThat(disc.y()).isEqualTo(63.5);
        assertThat(accepted.transition().events()).containsExactly(new MatchEvent.ShotStarted(SHOT, Team.RED, 1));
        assertThat(accepted.shot())
                .isEqualTo(new Shot(SHOT, match.id(), 1, RED_PLAYER, Team.RED, 1, request, 1, NOW));
    }

    @Test
    void theDeadlineItselfIsAlreadyTooLate() {
        assertThat(match.launch(valid(), Team.RED, SHOT, DISC, engine, DEADLINE.minusNanos(1_000))).isNotNull();

        assertRefused(match, valid(), Team.RED, DEADLINE, MatchRefusal.DEADLINE_EXPIRED);
    }

    /** Each case is also wrong in everything that is checked later. */
    @Test
    void theFirstProblemInTheDocumentedOrderIsReported() {
        LaunchRequest allWrong = request(9, "0", "0", "89", "68.5555", "0");
        Match simulating = match.launch(valid(), Team.RED, SHOT, DISC, engine, NOW).transition().match();

        assertRefused(match, allWrong, Team.BLUE, DEADLINE, MatchRefusal.WRONG_TURN);
        assertRefused(simulating, allWrong, Team.BLUE, DEADLINE, MatchRefusal.WRONG_TURN);
        assertRefused(simulating, allWrong, Team.RED, DEADLINE, MatchRefusal.MATCH_NOT_AIMING);
        assertRefused(match, allWrong, Team.RED, DEADLINE, MatchRefusal.STALE_MATCH_STATE);
        assertRefused(match, request(0, "0", "0", "89", "68.5555", "0"), Team.RED, DEADLINE,
                MatchRefusal.DEADLINE_EXPIRED);
        assertRefused(match, request(0, "0", "0", "89", "68", "0"), Team.RED, NOW, MatchRefusal.INVALID_PARAMETER);
    }

    @ParameterizedTest
    @EnumSource(names = {"ROUND_INTERVAL", "FINISHED", "ABANDONED"})
    void nobodyLaunchesOutsideARound(MatchPhase phase) {
        MatchState state = match.state();
        Match over = match.advance(
                new MatchState(phase, state.round(), state.roundWins(), state.readyTeams(), state.winner(),
                        state.endReason()),
                Optional.of(DEADLINE).filter(_ -> Match.TIMED_PHASES.contains(phase)), List.of(), NOW).match();

        for (Team team : Team.values()) {
            assertRefused(over, valid(), team, NOW, MatchRefusal.MATCH_NOT_AIMING);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "125.0001, 635,      0,       68,       0,        INVALID_PARAMETER",
        "125,      635.0001, 0,       68,       0,        INVALID_PARAMETER",
        "125,      635,      1e-9,    68,       0,        INVALID_PARAMETER",
        "125,      635,      0,       68.1234,  0,        INVALID_PARAMETER",
        "125,      635,      0,       68,       0.0001,   INVALID_PARAMETER",
        "125,      635,      88.001,  68,       0,        INVALID_PARAMETER",
        "125,      635,      0,       2.999,    0,        INVALID_PARAMETER",
        "125,      635,      0,       100.001,  0,        INVALID_PARAMETER",
        "125,      635,      0,       68,       -360.001, INVALID_PARAMETER",
        "125,      635,      0,       100E2147483647, 0,  INVALID_PARAMETER",
        "34.999,   635,      0,       68,       0,        INVALID_POSITION",
        "215.001,  635,      0,       68,       0,        INVALID_POSITION",
        "125,      1235.001, 0,       68,       0,        INVALID_POSITION",
        "1e999999, 635,      0,       68,       0,        INVALID_POSITION",
    })
    void refusesIllegalNumbers(
            String x, String y, String angle, String power, String spin, MatchRefusal expected) {
        assertRefused(match, request(0, x, y, angle, power, spin), Team.RED, NOW, expected);
    }

    @ParameterizedTest
    @CsvSource({"35, 35, -88, 3, -360", "215, 1235, 88, 100, 360", "125.000000, 635.0, 0.0, 68.5000, 0E+5"})
    void acceptsTheExactLimitsAndUselessZeros(String x, String y, String angle, String power, String spin) {
        assertThat(match.launch(request(0, x, y, angle, power, spin), Team.RED, SHOT, DISC, engine, NOW)).isNotNull();
    }

    @Test
    void refusesADiscOverAnother() {
        RoundState round = match.state().round();
        RoundState occupied = new RoundState(round.number(), round.starter(), round.redSide(), round.turn(),
                round.shotsUsed(), round.shotLimit(), List.of(DiscState.atRest(new UUID(0, 9), Team.BLUE, 12.5, 63.5)),
                round.score(), Optional.empty(), false);
        MatchState state = match.state();
        Match blocked = match.advance(
                new MatchState(state.phase(), occupied, state.roundWins(), state.readyTeams(), state.winner(),
                        state.endReason()), match.deadlineAt(), List.of(), NOW).match();

        assertRefused(blocked, request(1, "150", "635", "0", "68", "0"), Team.RED, NOW, MatchRefusal.DISC_OVERLAP);
    }

    @Test
    void equalNumbersMakeEqualRequests() {
        assertThat(request(0, "125.000", "6.35E2", "0.0", "68.50", "-0"))
                .isEqualTo(request(0, "125", "635", "0", "68.5", "0"))
                .isNotEqualTo(request(0, "125.001", "635", "0", "68.5", "0"));
    }

    @Test
    void onlyThePlayersHaveATeam() {
        assertThat(match.teamOf(RED_PLAYER)).contains(Team.RED);
        assertThat(match.teamOf(new UUID(0, 99))).isEmpty();
    }

    private void assertRefused(Match target, LaunchRequest request, Team team, Instant now, MatchRefusal expected) {
        assertThatThrownBy(() -> target.launch(request, team, SHOT, DISC, engine, now))
                .isInstanceOfSatisfying(MatchRefusedException.class, exception -> {
                    assertThat(exception.refusal()).isEqualTo(expected);
                    assertThat(exception.currentStateVersion()).isEqualTo(target.stateVersion());
                });
    }

    private static LaunchRequest valid() {
        return request(0, "125", "635", "0", "68.5", "0");
    }

    private static LaunchRequest request(
            long version, String x, String y, String angle, String power, String spin) {
        return new LaunchRequest(COMMAND, version, new BigDecimal(x), new BigDecimal(y), new BigDecimal(angle),
                new BigDecimal(power), new BigDecimal(spin));
    }
}

package br.com.discstrike.match.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.engine.match.EndReason;
import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.rules.MatchRules;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** One attempt per team, so that two shots already decide a round. Red starts on the left. */
class MatchSettlementTest {

    private static final UUID RED_PLAYER = new UUID(0, 1);
    private static final UUID BLUE_PLAYER = new UUID(0, 2);
    private static final Instant START = Instant.parse("2026-12-31T12:00:00Z");
    private static final Instant NOW = START.plusSeconds(10);
    /** From x = 125 mm, stops at the centre of the target, 1,715 mm away: v² = 2 x 95 cm/s² x 171.5 cm. */
    private static final String TO_THE_CENTRE = "68.118";
    /** Stops about 2,280 mm away, inside the launch zone of the opponent. */
    private static final String TO_THE_OTHER_ZONE = "78.5";
    private static final String WEAKEST = "3";

    private final MatchRules bestOfThree = rules(2);

    @Test
    void aSettledShotGivesTheTurnToTheOpponent() {
        Match simulating = launch(started(bestOfThree, PhysicsConfig.java1()), Team.RED, TO_THE_CENTRE, bestOfThree);

        ShotSettlement settlement = settle(simulating, bestOfThree);

        Match next = settlement.transition().match();
        ShotResult result = settlement.result().orElseThrow();
        assertThat(settlement.status()).isEqualTo(ShotStatus.SETTLED);
        assertThat(result.score()).isEqualTo(new TeamTally(5, 0));
        assertThat(result.discs()).isEqualTo(next.state().round().discs()).hasSize(1);
        assertThat(result.removedDiscIds()).isEmpty();
        assertThat(next.state().phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(next.stateVersion()).isEqualTo(simulating.stateVersion() + 1);
        assertThat(next.deadlineAt()).contains(NOW.plusSeconds(45));
        assertThat(settlement.transition().events()).containsExactly(
                new MatchEvent.ShotSettled(settlement.shotId(), result),
                new MatchEvent.TurnStarted(Team.BLUE, BLUE_PLAYER, NOW.plusSeconds(45), 1));
    }

    @Test
    void aDiscInTheOtherLaunchZoneIsReportedAsRemoved() {
        Match simulating =
                launch(started(bestOfThree, PhysicsConfig.java1()), Team.RED, TO_THE_OTHER_ZONE, bestOfThree);
        UUID disc = simulating.state().round().launchedDisc().orElseThrow().id();

        ShotResult result = settle(simulating, bestOfThree).result().orElseThrow();

        assertThat(result.removedDiscIds()).containsExactly(disc);
        assertThat(result.discs()).isEmpty();
        assertThat(result.score()).isEqualTo(TeamTally.ZERO);
    }

    @Test
    void aTieGivesOneMoreAttemptToEachTeam() {
        MatchTransition first = play(started(bestOfThree, PhysicsConfig.java1()), WEAKEST, WEAKEST, bestOfThree);

        assertThat(first.match().state().phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(first.events()).element(1).isEqualTo(new MatchEvent.TieBreakStarted(1, 2, Team.RED));
        assertThat(first.events()).element(2)
                .isEqualTo(new MatchEvent.TurnStarted(Team.RED, RED_PLAYER, NOW.plusSeconds(45), 2));
        assertThat(first.events()).hasSize(3);
    }

    @Test
    void theEndOfARoundStartsTheInterval() {
        MatchTransition ended =
                play(started(bestOfThree, PhysicsConfig.java1()), TO_THE_CENTRE, WEAKEST, bestOfThree);

        assertThat(ended.match().state().phase()).isEqualTo(MatchPhase.ROUND_INTERVAL);
        assertThat(ended.match().deadlineAt()).contains(NOW.plusSeconds(60));
        assertThat(ended.events()).hasSize(2).last().isEqualTo(new MatchEvent.RoundFinished(
                Team.RED, new TeamTally(5, 0), new TeamTally(1, 0), Optional.of(NOW.plusSeconds(60))));
    }

    @Test
    void theLastRoundEndsTheMatch() {
        MatchRules oneRound = rules(1);

        MatchTransition ended = play(started(oneRound, PhysicsConfig.java1()), TO_THE_CENTRE, WEAKEST, oneRound);

        assertThat(ended.match().state().phase()).isEqualTo(MatchPhase.FINISHED);
        assertThat(ended.match().deadlineAt()).isEmpty();
        assertThat(ended.events()).hasSize(3).endsWith(
                new MatchEvent.RoundFinished(
                        Team.RED, new TeamTally(5, 0), new TeamTally(1, 0), Optional.empty()),
                new MatchEvent.MatchFinished(Optional.of(Team.RED), EndReason.ROUNDS_WON, new TeamTally(1, 0)));
    }

    @Test
    void theFirstFailureGivesTheAttemptBackAndTheSecondEndsTheMatch() {
        Match before = started(bestOfThree, neverSettles());

        ShotSettlement first = settle(launch(before, Team.RED, WEAKEST, bestOfThree), bestOfThree);

        Match retrying = first.transition().match();
        assertThat(first.status()).isEqualTo(ShotStatus.VOIDED);
        assertThat(first.result()).isEmpty();
        assertThat(retrying.state().phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(retrying.state().round().turn()).isEqualTo(Team.RED);
        assertThat(retrying.state().round().shotsUsed()).isEqualTo(TeamTally.ZERO);
        assertThat(retrying.deadlineAt()).contains(NOW.plusSeconds(45));
        assertThat(first.transition().events()).containsExactly(
                new MatchEvent.ShotVoided(first.shotId(), Team.RED, 1, List.of()),
                new MatchEvent.TurnStarted(Team.RED, RED_PLAYER, NOW.plusSeconds(45), 1));

        ShotSettlement second = settle(launch(retrying, Team.RED, WEAKEST, bestOfThree), bestOfThree);

        assertThat(second.status()).isEqualTo(ShotStatus.VOIDED);
        assertThat(second.transition().match().state().phase()).isEqualTo(MatchPhase.ABANDONED);
        assertThat(second.transition().match().deadlineAt()).isEmpty();
        assertThat(second.transition().events()).containsExactly(
                new MatchEvent.ShotVoided(second.shotId(), Team.RED, 1, List.of()),
                new MatchEvent.MatchFinished(Optional.empty(), EndReason.PHYSICS_FAILURE, TeamTally.ZERO));
    }

    @Test
    void onlyTheSimulatedStateIsStillSimulating() {
        Match before = started(bestOfThree, PhysicsConfig.java1());
        Match simulating = launch(before, Team.RED, WEAKEST, bestOfThree);
        Match anotherDisc = launch(before, Team.RED, WEAKEST, bestOfThree);
        Match newerVersion = simulating.advance(simulating.state(), Optional.empty(), List.of(), NOW).match();

        assertThat(simulating.isStillSimulating(simulating)).isTrue();
        assertThat(anotherDisc.isStillSimulating(simulating)).isFalse();
        assertThat(newerVersion.isStillSimulating(simulating)).isFalse();
        assertThat(before.isStillSimulating(before)).isFalse();
        assertThat(settle(simulating, bestOfThree).transition().match().isStillSimulating(simulating)).isFalse();
    }

    @Test
    void refusesOtherRulesThanTheFrozenOnes() {
        Match match = started(bestOfThree, PhysicsConfig.java1());

        assertThatThrownBy(() -> match.engine(MatchRules.digital03()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("test-2");
    }

    private static MatchTransition play(Match match, String redPower, String bluePower, MatchRules rules) {
        Match afterRed = settle(launch(match, Team.RED, redPower, rules), rules).transition().match();
        return settle(launch(afterRed, Team.BLUE, bluePower, rules), rules).transition();
    }

    private static Match launch(Match match, Team team, String power, MatchRules rules) {
        LaunchRequest request = new LaunchRequest(UUID.randomUUID(), match.stateVersion(),
                new BigDecimal(team == Team.RED ? "125" : "2415"), new BigDecimal("635"), BigDecimal.ZERO,
                new BigDecimal(power), BigDecimal.ZERO);
        return match.launch(request, team, UUID.randomUUID(), UUID.randomUUID(), match.engine(rules), NOW)
                .transition().match();
    }

    private static ShotSettlement settle(Match simulating, MatchRules rules) {
        ShotSimulation simulation = simulating.engine(rules).simulate(simulating.state());
        simulation.runToEnd();
        return simulating.settle(UUID.randomUUID(), simulation, Optional.empty(), rules, NOW);
    }

    private static Match started(MatchRules rules, PhysicsConfig physics) {
        return Match.start(new UUID(0, 20), new UUID(0, 10), rules.version(), physics,
                List.of(new MatchPlayer(RED_PLAYER, Team.RED), new MatchPlayer(BLUE_PLAYER, Team.BLUE)),
                new MatchEngine(physics, rules).start(Team.RED), START).match();
    }

    private static MatchRules rules(int roundsToWin) {
        MatchRules official = MatchRules.digital03();
        return new MatchRules("test-" + roundsToWin, official.table(), official.launchLimits(), 1, roundsToWin);
    }

    private static PhysicsConfig neverSettles() {
        PhysicsConfig official = PhysicsConfig.java1();
        return new PhysicsConfig("test", official.ticksPerSecond(), official.solverPasses(),
                official.linearDeceleration(), official.angularDeceleration(), official.wallRestitution(),
                official.discRestitution(), official.contactFriction(), official.maxLaunchSpeed(),
                official.restSpeed(), official.restSpin(), official.settleTicks(), 5);
    }
}

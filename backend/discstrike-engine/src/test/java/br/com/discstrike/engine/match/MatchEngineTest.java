package br.com.discstrike.engine.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.rules.LaunchCommand;
import br.com.discstrike.engine.rules.LaunchRejection;
import br.com.discstrike.engine.rules.MatchRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MatchEngineTest {

    /** Stops on the opponent's yellow centre from the middle of the launch zone. */
    private static final double SCORING_POWER = 68;
    /** Stops well before the middle of the table. */
    private static final double DEFENSIVE_POWER = 30;

    private final MatchEngine engine = engine(PhysicsConfig.java1());
    private long lastDiscId;

    @Test
    void startsWithTheDrawnTeamAndRedOnTheLeft() {
        MatchState state = engine.start(Team.BLUE);

        assertThat(state.phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(state.round().number()).isEqualTo(1);
        assertThat(state.round().turn()).isEqualTo(Team.BLUE);
        assertThat(state.round().redSide()).isEqualTo(Side.LEFT);
        assertThat(state.round().shotLimit()).isEqualTo(8);
        assertThat(state.round().discs()).isEmpty();
        assertThat(state.winner()).isEmpty();
    }

    @Test
    void scoresAfterTheDiscsSettleAndPassesTheTurn() {
        MatchState simulating = accepted(engine.launch(engine.start(Team.RED), shot(Team.RED, SCORING_POWER)));

        assertThat(simulating.phase()).isEqualTo(MatchPhase.SIMULATING);
        assertThat(simulating.round().shotsUsed()).isEqualTo(new TeamTally(1, 0));
        assertThat(simulating.round().score()).isEqualTo(TeamTally.ZERO);

        MatchState settled = settle(simulating).state();

        assertThat(settled.phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(settled.round().score()).isEqualTo(new TeamTally(5, 0));
        assertThat(settled.round().turn()).isEqualTo(Team.BLUE);
        assertThat(settled.round().discs()).hasSize(1);
    }

    @Test
    @DisplayName("RULE-02: a disc that ends in the opponent's zone leaves the table")
    void removesDiscFromTheOpponentZone() {
        LaunchCommand command = shot(Team.RED, 78);

        ShotOutcome.Settled outcome = settle(accepted(engine.launch(engine.start(Team.RED), command)));

        assertThat(outcome.removedDiscIds()).containsExactly(command.discId());
        assertThat(outcome.state().round().discs()).isEmpty();
        assertThat(outcome.state().round().score()).isEqualTo(TeamTally.ZERO);
        assertThat(outcome.state().round().shotsUsed()).isEqualTo(new TeamTally(1, 0));
    }

    @Test
    @DisplayName("RULE-03: a disc that does not cross the middle stays as a defender")
    void keepsDefensiveDisc() {
        MatchState state = play(engine.start(Team.RED), DEFENSIVE_POWER);

        assertThat(state.round().discs()).hasSize(1);
        assertThat(state.round().discs().getFirst().x()).isLessThan(127);
        assertThat(state.round().score()).isEqualTo(TeamTally.ZERO);
    }

    @Test
    @DisplayName("RULE-04: teams alternate eight attempts each and the round ends without extra shots")
    void playsEightAttemptsPerTeam() {
        MatchState state = play(engine.start(Team.RED), SCORING_POWER);
        List<Team> turns = new ArrayList<>(List.of(Team.RED));
        while (state.phase() == MatchPhase.AIMING) {
            turns.add(state.round().turn());
            state = engine.timeout(state);
        }

        assertThat(turns).hasSize(16);
        for (int i = 0; i < turns.size(); i++) {
            assertThat(turns.get(i)).isEqualTo(i % 2 == 0 ? Team.RED : Team.BLUE);
        }
        assertThat(state.phase()).isEqualTo(MatchPhase.ROUND_INTERVAL);
        assertThat(state.round().shotsUsed()).isEqualTo(new TeamTally(8, 8));
        assertThat(state.round().score()).isEqualTo(new TeamTally(5, 0));
        assertThat(state.roundWins()).isEqualTo(new TeamTally(1, 0));
    }

    @Test
    @DisplayName("RULE-05: a 0-0 tie adds complete pairs, always opened by the round starter")
    void breaksScorelessTieWithCompletePairs() {
        MatchState state = timeouts(engine.start(Team.BLUE), 16);
        assertThat(state.phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(state.round().shotLimit()).isEqualTo(9);
        assertThat(state.round().turn()).isEqualTo(Team.BLUE);

        state = timeouts(state, 2);
        assertThat(state.round().shotLimit()).isEqualTo(10);
        assertThat(state.round().turn()).isEqualTo(Team.BLUE);

        state = play(state, SCORING_POWER);
        assertThat(state.phase()).as("the pair must be completed first").isEqualTo(MatchPhase.AIMING);
        assertThat(state.round().turn()).isEqualTo(Team.RED);

        state = engine.timeout(state);
        assertThat(state.phase()).isEqualTo(MatchPhase.ROUND_INTERVAL);
        assertThat(state.roundWins()).isEqualTo(new TeamTally(0, 1));
    }

    @Test
    @DisplayName("RULE-05: a tie with points keeps the discs on the table")
    void breaksTieWithPoints() {
        MatchState state = play(engine.start(Team.RED), SCORING_POWER);
        // Aimed at the other target from below, so it does not touch the red disc.
        LaunchCommand blueShot = new LaunchCommand(nextDiscId(), Team.BLUE, 2415, 900, -8.78, 68.5, 0);
        state = settle(accepted(engine.launch(state, blueShot))).state();
        assertThat(state.round().score()).isEqualTo(new TeamTally(5, 5));

        state = timeouts(state, 14);

        assertThat(state.phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(state.round().shotLimit()).isEqualTo(9);
        assertThat(state.round().discs()).hasSize(2);
        assertThat(state.round().score()).isEqualTo(new TeamTally(5, 5));
    }

    @Test
    @DisplayName("RULE-06: the third round win ends the match, whatever the points")
    void thirdRoundWinEndsTheMatch() {
        MatchState state = engine.start(Team.RED);
        Team[] winners = {Team.RED, Team.BLUE, Team.BLUE, Team.RED, Team.BLUE};
        for (Team winner : winners) {
            if (state.phase() == MatchPhase.ROUND_INTERVAL) {
                state = engine.startNextRound(state);
            }
            assertThat(state.winner()).isEmpty();
            state = winRound(state, winner);
        }

        assertThat(state.phase()).isEqualTo(MatchPhase.FINISHED);
        assertThat(state.roundWins()).isEqualTo(new TeamTally(2, 3));
        assertThat(state.round().number()).isEqualTo(5);
        assertThat(state.winner()).contains(Team.BLUE);
        assertThat(state.endReason()).contains(EndReason.ROUNDS_WON);
    }

    @Test
    @DisplayName("RULE-07: the next round swaps ends and starter and clears the table")
    void nextRoundSwapsEndsAndStarter() {
        MatchState next = engine.startNextRound(winRound(engine.start(Team.RED), Team.RED));

        assertThat(next.phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(next.round()).isEqualTo(new RoundState(2, Team.BLUE, Side.RIGHT, Team.BLUE, TeamTally.ZERO, 8,
                List.of(), TeamTally.ZERO, Optional.empty(), false));
        assertThat(next.roundWins()).isEqualTo(new TeamTally(1, 0));
    }

    @Test
    @DisplayName("RULE-07: only both teams together shorten the interval")
    void bothTeamsReadyStartTheNextRound() {
        MatchState interval = winRound(engine.start(Team.RED), Team.RED);

        MatchState redReady = engine.markReady(interval, Team.RED);
        assertThat(redReady.phase()).isEqualTo(MatchPhase.ROUND_INTERVAL);
        assertThat(redReady.readyTeams()).containsExactly(Team.RED);
        assertThat(engine.markReady(redReady, Team.RED)).isEqualTo(redReady);

        MatchState next = engine.markReady(redReady, Team.BLUE);
        assertThat(next.phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(next.round().number()).isEqualTo(2);
        assertThat(next.readyTeams()).isEmpty();
    }

    @Test
    @DisplayName("RULE-08: a timeout consumes the attempt without creating a disc")
    void timeoutConsumesTheAttempt() {
        MatchState state = engine.timeout(engine.start(Team.RED));

        assertThat(state.round().shotsUsed()).isEqualTo(new TeamTally(1, 0));
        assertThat(state.round().discs()).isEmpty();
        assertThat(state.round().turn()).isEqualTo(Team.BLUE);
    }

    @Test
    @DisplayName("RULE-09: launches out of turn, while simulating or invalid are refused")
    void refusesIllegalLaunches() {
        MatchState aiming = engine.start(Team.RED);
        MatchState simulating = accepted(engine.launch(aiming, shot(Team.RED, SCORING_POWER)));

        assertRejected(engine.launch(aiming, shot(Team.BLUE, SCORING_POWER)), LaunchRejection.WRONG_TURN);
        assertRejected(engine.launch(simulating, shot(Team.BLUE, 50)), LaunchRejection.MATCH_NOT_AIMING);
        assertRejected(engine.launch(aiming, shot(Team.RED, 101)), LaunchRejection.INVALID_PARAMETER);
        LaunchCommand fromOpponentZone = new LaunchCommand(nextDiscId(), Team.RED, 2415, 635, 0, 50, 0);
        assertRejected(engine.launch(aiming, fromOpponentZone), LaunchRejection.INVALID_POSITION);
    }

    @Test
    void refusesLaunchOverAnotherDisc() {
        MatchState state = play(engine.start(Team.RED), 3);
        state = engine.timeout(state);

        assertRejected(engine.launch(state, shot(Team.RED, 50)), LaunchRejection.DISC_OVERLAP);
    }

    @Test
    @DisplayName("RULE-12: the first physics failure gives the attempt back with the table restored")
    void firstPhysicsFailureRepeatsTheAttempt() {
        MatchEngine unstable = engine(withMaxTicks(1));
        MatchState before = play(engine.start(Team.RED), SCORING_POWER);
        MatchState simulating = accepted(unstable.launch(before, shot(Team.BLUE, 50)));

        MatchState after = voided(unstable, simulating);

        assertThat(after.phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(after.round().turn()).isEqualTo(Team.BLUE);
        assertThat(after.round().shotsUsed()).isEqualTo(before.round().shotsUsed());
        assertThat(after.round().discs()).isEqualTo(before.round().discs());
        assertThat(after.round().score()).isEqualTo(before.round().score());
        assertThat(after.round().retryingShot()).isTrue();
    }

    @Test
    @DisplayName("RULE-12: the second failure in a row ends the match without a winner")
    void secondPhysicsFailureEndsTheMatch() {
        MatchEngine unstable = engine(withMaxTicks(1));
        MatchState retrying = voided(
                unstable, accepted(unstable.launch(unstable.start(Team.RED), shot(Team.RED, 50))));

        MatchState ended = voided(unstable, accepted(unstable.launch(retrying, shot(Team.RED, 50))));

        assertThat(ended.phase()).isEqualTo(MatchPhase.ABANDONED);
        assertThat(ended.winner()).isEmpty();
        assertThat(ended.endReason()).contains(EndReason.PHYSICS_FAILURE);
        assertThat(ended.round().discs()).isEmpty();
    }

    @Test
    @DisplayName("RULE-12: a settled shot or a timeout clears the failure")
    void finishedAttemptClearsTheFailure() {
        MatchEngine unstable = engine(withMaxTicks(1));
        MatchState retrying = voided(
                unstable, accepted(unstable.launch(unstable.start(Team.RED), shot(Team.RED, 50))));

        assertThat(play(retrying, SCORING_POWER).round().retryingShot()).isFalse();
        assertThat(engine.timeout(retrying).round().retryingShot()).isFalse();
    }

    @Test
    @DisplayName("PHY-06: a pending shot can be simulated again from its state")
    void pendingShotCanBeReplayed() {
        MatchState simulating = accepted(engine.launch(engine.start(Team.RED), shot(Team.RED, SCORING_POWER)));

        assertThat(settle(simulating)).isEqualTo(settle(simulating));
    }

    @Test
    void refusesOperationsInTheWrongPhase() {
        MatchState aiming = engine.start(Team.RED);
        MatchState simulating = accepted(engine.launch(aiming, shot(Team.RED, SCORING_POWER)));
        ShotSimulation running = engine.simulate(simulating);

        assertThatIllegalStateException().isThrownBy(() -> engine.timeout(simulating));
        assertThatIllegalStateException().isThrownBy(() -> engine.simulate(aiming));
        assertThatIllegalStateException().isThrownBy(() -> engine.settle(aiming, running));
        assertThatIllegalStateException().isThrownBy(() -> engine.settle(simulating, running));
        assertThatIllegalStateException().isThrownBy(() -> engine.startNextRound(aiming));
        assertThatIllegalStateException().isThrownBy(() -> engine.markReady(aiming, Team.RED));
    }

    @Test
    void refusesTheSimulationOfAnotherShot() {
        MatchState first = accepted(engine.launch(engine.start(Team.RED), shot(Team.RED, SCORING_POWER)));
        MatchState second = accepted(engine.launch(engine.start(Team.RED), shot(Team.RED, SCORING_POWER)));
        ShotSimulation other = engine.simulate(second);
        other.runToEnd();

        assertThatIllegalArgumentException().isThrownBy(() -> engine.settle(first, other));
    }

    @Test
    void refusesReusedDiscId() {
        LaunchCommand first = shot(Team.RED, SCORING_POWER);
        MatchState state = settle(accepted(engine.launch(engine.start(Team.RED), first))).state();
        LaunchCommand reused = new LaunchCommand(first.discId(), Team.BLUE, 2415, 635, 0, 50, 0);

        assertThatIllegalArgumentException().isThrownBy(() -> engine.launch(state, reused));
    }

    @Test
    void refusesInvalidMatchRulesAndStates() {
        MatchState aiming = engine.start(Team.RED);

        assertThatIllegalArgumentException().isThrownBy(() -> rules(0, 3));
        assertThatIllegalArgumentException().isThrownBy(() -> rules(8, 0));
        assertThatIllegalArgumentException().isThrownBy(
                () -> MatchState.playing(MatchPhase.SIMULATING, aiming.round(), TeamTally.ZERO));
        assertThatIllegalArgumentException().isThrownBy(() -> RoundState.first(Team.RED, 0));
    }

    private static MatchEngine engine(PhysicsConfig physics) {
        return new MatchEngine(physics, MatchRules.digital03());
    }

    private static MatchRules rules(int regularShots, int roundsToWin) {
        MatchRules base = MatchRules.digital03();
        return new MatchRules("test", base.table(), base.launchLimits(), regularShots, roundsToWin);
    }

    private static PhysicsConfig withMaxTicks(int maxTicks) {
        PhysicsConfig base = PhysicsConfig.java1();
        return new PhysicsConfig("test", base.ticksPerSecond(), base.solverPasses(), base.linearDeceleration(),
                base.angularDeceleration(), base.wallRestitution(), base.discRestitution(), base.contactFriction(),
                base.maxLaunchSpeed(), base.restSpeed(), base.restSpin(), base.settleTicks(), maxTicks);
    }

    @Test
    void aTeamCanGiveUpWhileAimingOrInTheInterval() {
        MatchState aiming = engine.start(Team.RED);
        MatchState interval = engine.markReady(winRound(aiming, Team.RED), Team.RED);

        for (MatchState state : List.of(aiming, interval)) {
            MatchState ended = engine.resign(state, Team.BLUE);

            assertThat(ended.phase()).isEqualTo(MatchPhase.ABANDONED);
            assertThat(ended.winner()).contains(Team.BLUE);
            assertThat(ended.endReason()).contains(EndReason.RESIGNED);
            assertThat(ended.round()).isEqualTo(state.round());
            assertThat(ended.roundWins()).isEqualTo(state.roundWins());
            assertThat(ended.readyTeams()).isEmpty();
        }
    }

    @Test
    void anAbsenceEndsTheMatchWithOrWithoutAWinner() {
        MatchState aiming = engine.start(Team.RED);

        MatchState won = engine.disconnect(aiming, Optional.of(Team.RED));
        MatchState empty = engine.disconnect(aiming, Optional.empty());

        assertThat(List.of(won.phase(), empty.phase())).containsOnly(MatchPhase.ABANDONED);
        assertThat(won.winner()).contains(Team.RED);
        assertThat(empty.winner()).isEmpty();
        assertThat(won.endReason()).contains(EndReason.DISCONNECTED).isEqualTo(empty.endReason());
    }

    @Test
    void aMatchIsNotAbandonedDuringAShotOrAfterItsEnd() {
        MatchState aiming = engine.start(Team.RED);
        MatchState simulating = accepted(engine.launch(aiming, shot(Team.RED, SCORING_POWER)));
        MatchState ended = engine.resign(aiming, Team.BLUE);

        for (MatchState state : List.of(simulating, ended)) {
            assertThatThrownBy(() -> engine.resign(state, Team.RED)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> engine.disconnect(state, Optional.empty()))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    private MatchState winRound(MatchState state, Team winner) {
        MatchState current = state;
        while (current.phase() == MatchPhase.AIMING) {
            boolean mustScore = current.round().turn() == winner && current.round().discs().isEmpty();
            current = mustScore ? play(current, SCORING_POWER) : engine.timeout(current);
        }
        return current;
    }

    private MatchState timeouts(MatchState state, int count) {
        MatchState current = state;
        for (int i = 0; i < count; i++) {
            current = engine.timeout(current);
        }
        return current;
    }

    private MatchState play(MatchState state, double power) {
        LaunchCommand command = shot(state.round().turn(), state.round().redSide(), power);
        return settle(accepted(engine.launch(state, command))).state();
    }

    private ShotOutcome.Settled settle(MatchState simulating) {
        ShotSimulation simulation = engine.simulate(simulating);
        simulation.runToEnd();
        ShotOutcome outcome = engine.settle(simulating, simulation);
        assertThat(outcome).isInstanceOf(ShotOutcome.Settled.class);
        return (ShotOutcome.Settled) outcome;
    }

    private static MatchState voided(MatchEngine unstable, MatchState simulating) {
        ShotSimulation simulation = unstable.simulate(simulating);
        simulation.runToEnd();
        ShotOutcome outcome = unstable.settle(simulating, simulation);
        assertThat(outcome).isInstanceOf(ShotOutcome.Voided.class);
        return outcome.state();
    }

    private static MatchState accepted(LaunchOutcome outcome) {
        assertThat(outcome).isInstanceOf(LaunchOutcome.Accepted.class);
        return ((LaunchOutcome.Accepted) outcome).state();
    }

    private static void assertRejected(LaunchOutcome outcome, LaunchRejection reason) {
        assertThat(outcome).isEqualTo(new LaunchOutcome.Rejected(reason));
    }

    private LaunchCommand shot(Team team, double power) {
        return shot(team, Side.LEFT, power);
    }

    private LaunchCommand shot(Team team, Side redSide, double power) {
        double xMm = team.side(redSide) == Side.LEFT ? 125 : 2415;
        return new LaunchCommand(nextDiscId(), team, xMm, 635, 0, power, 0);
    }

    private UUID nextDiscId() {
        return new UUID(0, ++lastDiscId);
    }
}

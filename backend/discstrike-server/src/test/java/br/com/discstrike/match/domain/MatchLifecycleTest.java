package br.com.discstrike.match.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import br.com.discstrike.engine.match.EndReason;
import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.rules.MatchRules;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Changes without a launch. One attempt per team, so that two attempts decide a round. Red starts on the left. */
class MatchLifecycleTest {

    private static final UUID RED_PLAYER = new UUID(0, 1);
    private static final UUID BLUE_PLAYER = new UUID(0, 2);
    private static final UUID SHOT = new UUID(0, 30);
    private static final Instant START = Instant.parse("2026-12-31T12:00:00Z");
    private static final Instant NOW = START.plusSeconds(45);
    private static final Instant INTERVAL_END = NOW.plusSeconds(60);
    private static final String TO_THE_CENTRE = "68.118";
    private static final String WEAKEST = "3";
    private static final Departure RED_RESIGNS = new Departure.Resignation(Team.BLUE, NOW);

    private final MatchRules rules = rules(2);
    private final Match match = started(rules);

    @Test
    void anExpiredTurnLosesTheAttemptWithoutADisc() {
        ExpiredTurn expired = match.expireTurn(SHOT, rules, NOW);

        Match next = expired.transition().match();
        assertThat(expired).extracting(ExpiredTurn::shotId, ExpiredTurn::roundNumber, ExpiredTurn::team,
                ExpiredTurn::attempt).containsExactly(SHOT, 1, Team.RED, 1);
        assertThat(next.state().round().shotsUsed()).isEqualTo(new TeamTally(1, 0));
        assertThat(next.state().round().discs()).isEmpty();
        assertThat(next.stateVersion()).isEqualTo(1);
        assertThat(next.deadlineAt()).contains(NOW.plusSeconds(45));
        assertThat(expired.transition().events()).containsExactly(
                new MatchEvent.TurnExpired(Team.RED, 1),
                new MatchEvent.TurnStarted(Team.BLUE, BLUE_PLAYER, NOW.plusSeconds(45), 1));
    }

    @Test
    void twoExpiredTurnsLeadToTheTieBreak() {
        MatchTransition tie = match.expireTurn(SHOT, rules, NOW).transition().match()
                .expireTurn(SHOT, rules, NOW).transition();

        assertThat(tie.events()).containsExactly(
                new MatchEvent.TurnExpired(Team.BLUE, 1),
                new MatchEvent.TieBreakStarted(1, 2, Team.RED),
                new MatchEvent.TurnStarted(Team.RED, RED_PLAYER, NOW.plusSeconds(45), 2));
    }

    @Test
    void anExpiredTurnCanEndTheRoundAndTheMatch() {
        MatchRules oneRound = rules(1);

        MatchTransition round = redScores(match, rules).expireTurn(SHOT, rules, NOW).transition();
        MatchTransition last = redScores(started(oneRound), oneRound).expireTurn(SHOT, oneRound, NOW).transition();

        assertThat(round.events()).containsExactly(
                new MatchEvent.TurnExpired(Team.BLUE, 1),
                new MatchEvent.RoundFinished(
                        Team.RED, new TeamTally(5, 0), new TeamTally(1, 0), Optional.of(INTERVAL_END)));
        assertThat(last.match().state().phase()).isEqualTo(MatchPhase.FINISHED);
        assertThat(last.events()).last().isEqualTo(
                new MatchEvent.MatchFinished(Optional.of(Team.RED), EndReason.ROUNDS_WON, new TeamTally(1, 0)));
    }

    @Test
    void oneReadyTeamKeepsTheIntervalAndItsDeadline() {
        Match interval = interval();

        MatchTransition ready = interval.markReady(Team.BLUE, 1, rules, NOW.plusSeconds(5));

        assertThat(ready.match().state().phase()).isEqualTo(MatchPhase.ROUND_INTERVAL);
        assertThat(ready.match().state().readyTeams()).containsExactly(Team.BLUE);
        assertThat(ready.match().deadlineAt()).contains(INTERVAL_END);
        assertThat(ready.match().stateVersion()).isEqualTo(interval.stateVersion() + 1);
        assertThat(ready.events()).containsExactly(new MatchEvent.RoundReadyChanged(1, Set.of(Team.BLUE)));
    }

    @Test
    void bothReadyTeamsStartTheNextRoundWithTheSidesAndTheStarterChanged() {
        Instant now = NOW.plusSeconds(5);

        MatchTransition next = interval().markReady(Team.BLUE, 1, rules, NOW).match()
                .markReady(Team.RED, 1, rules, now);

        assertNextRound(next, now);
        assertThat(next.events()).first()
                .isEqualTo(new MatchEvent.RoundReadyChanged(1, Set.of(Team.RED, Team.BLUE)));
        assertThat(next.events()).hasSize(3);
    }

    @Test
    void theEndOfTheIntervalStartsTheNextRoundEvenIfNobodyIsReady() {
        MatchTransition next = interval().startNextRound(rules, INTERVAL_END);

        assertNextRound(next, INTERVAL_END);
        assertThat(next.events()).hasSize(2);
    }

    @Test
    void refusesReadinessOutsideTheIntervalOfThatRound() {
        Match interval = interval();

        assertRefused(match, 1, NOW, MatchRefusal.MATCH_NOT_IN_INTERVAL);
        assertRefused(interval, 2, INTERVAL_END, MatchRefusal.STALE_MATCH_STATE);
        assertRefused(interval, 1, INTERVAL_END, MatchRefusal.DEADLINE_EXPIRED);
        assertThat(interval.markReady(Team.RED, 1, rules, INTERVAL_END.minusNanos(1_000))).isNotNull();
    }

    @Test
    void aDepartureEndsTheMatchAtOnce() {
        for (Match current : List.of(match, interval())) {
            MatchTransition ended = current.end(RED_RESIGNS, rules, NOW);

            assertThat(ended.match().isOver()).isTrue();
            assertThat(ended.match().deadlineAt()).isEmpty();
            assertThat(ended.events()).containsExactly(new MatchEvent.MatchFinished(
                    Optional.of(Team.BLUE), EndReason.RESIGNED, current.state().roundWins()));
        }
        assertThat(match.isOver()).isFalse();
    }

    @Test
    void aDepartureDuringAShotIsAppliedWithItsResult() {
        ShotSettlement settlement =
                settle(launch(match, Team.RED, TO_THE_CENTRE, rules), Optional.of(RED_RESIGNS), rules);

        assertThat(settlement.result().orElseThrow().score()).isEqualTo(new TeamTally(5, 0));
        assertThat(settlement.transition().match().state().phase()).isEqualTo(MatchPhase.ABANDONED);
        assertThat(settlement.transition().match().state().round().score()).isEqualTo(new TeamTally(5, 0));
        assertThat(settlement.transition().events()).containsExactly(
                new MatchEvent.ShotSettled(settlement.shotId(), settlement.result().orElseThrow()),
                new MatchEvent.MatchFinished(Optional.of(Team.BLUE), EndReason.RESIGNED, TeamTally.ZERO));
    }

    @Test
    void aDepartureDuringTheShotThatEndsTheRoundKeepsTheRound() {
        Match lastShot = launch(redScores(match, rules), Team.BLUE, WEAKEST, rules);

        MatchTransition ended = settle(lastShot, Optional.of(RED_RESIGNS), rules).transition();

        assertThat(ended.events().subList(1, 3)).containsExactly(
                new MatchEvent.RoundFinished(
                        Team.RED, new TeamTally(5, 0), new TeamTally(1, 0), Optional.empty()),
                new MatchEvent.MatchFinished(Optional.of(Team.BLUE), EndReason.RESIGNED, new TeamTally(1, 0)));
        assertThat(ended.events()).hasSize(3);
    }

    @Test
    void theShotThatEndsTheMatchPrevailsOverADeparture() {
        MatchRules oneRound = rules(1);
        Match lastShot = launch(redScores(started(oneRound), oneRound), Team.BLUE, WEAKEST, oneRound);

        Match ended = settle(lastShot, Optional.of(RED_RESIGNS), oneRound).transition().match();

        assertThat(ended.state().phase()).isEqualTo(MatchPhase.FINISHED);
        assertThat(ended.state().winner()).contains(Team.RED);
        assertThat(ended.state().endReason()).contains(EndReason.ROUNDS_WON);
    }

    private static void assertNextRound(MatchTransition next, Instant now) {
        Match match = next.match();
        assertThat(match.state().phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(match.state().round().number()).isEqualTo(2);
        assertThat(match.state().round().score()).isEqualTo(TeamTally.ZERO);
        assertThat(match.state().round().shotsUsed()).isEqualTo(TeamTally.ZERO);
        assertThat(match.state().round().discs()).isEmpty();
        assertThat(match.state().roundWins()).isEqualTo(new TeamTally(1, 0));
        assertThat(match.state().readyTeams()).isEmpty();
        assertThat(match.deadlineAt()).contains(now.plusSeconds(45));
        assertThat(next.events()).endsWith(
                new MatchEvent.RoundStarted(2, Side.RIGHT, Team.BLUE),
                new MatchEvent.TurnStarted(Team.BLUE, BLUE_PLAYER, now.plusSeconds(45), 1));
    }

    private void assertRefused(Match current, int round, Instant now, MatchRefusal expected) {
        assertThatExceptionOfType(MatchRefusedException.class)
                .isThrownBy(() -> current.markReady(Team.RED, round, rules, now))
                .satisfies(refused -> {
                    assertThat(refused.refusal()).isEqualTo(expected);
                    assertThat(refused.currentStateVersion()).isEqualTo(current.stateVersion());
                });
    }

    /** Red won the first round, at {@link #NOW}. */
    private Match interval() {
        return redScores(match, rules).expireTurn(SHOT, rules, NOW).transition().match();
    }

    private static Match redScores(Match match, MatchRules rules) {
        return settle(launch(match, Team.RED, TO_THE_CENTRE, rules), Optional.empty(), rules).transition().match();
    }

    private static Match launch(Match match, Team team, String power, MatchRules rules) {
        LaunchRequest request = new LaunchRequest(UUID.randomUUID(), match.stateVersion(),
                new BigDecimal(team == Team.RED ? "125" : "2415"), new BigDecimal("635"), BigDecimal.ZERO,
                new BigDecimal(power), BigDecimal.ZERO);
        return match.launch(request, team, UUID.randomUUID(), UUID.randomUUID(), match.engine(rules), START)
                .transition().match();
    }

    private static ShotSettlement settle(Match simulating, Optional<Departure> departure, MatchRules rules) {
        ShotSimulation simulation = simulating.engine(rules).simulate(simulating.state());
        simulation.runToEnd();
        return simulating.settle(SHOT, simulation, departure, rules, START);
    }

    private static Match started(MatchRules rules) {
        PhysicsConfig physics = PhysicsConfig.java1();
        return Match.start(new UUID(0, 20), new UUID(0, 10), rules.version(), physics,
                List.of(new MatchPlayer(RED_PLAYER, Team.RED), new MatchPlayer(BLUE_PLAYER, Team.BLUE)),
                new MatchEngine(physics, rules).start(Team.RED), START).match();
    }

    private static MatchRules rules(int roundsToWin) {
        MatchRules official = MatchRules.digital03();
        return new MatchRules("test-" + roundsToWin, official.table(), official.launchLimits(), 1, roundsToWin);
    }
}

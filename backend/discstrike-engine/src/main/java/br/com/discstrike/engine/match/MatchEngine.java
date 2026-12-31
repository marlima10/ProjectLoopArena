package br.com.discstrike.engine.match;

import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.rules.LaunchCommand;
import br.com.discstrike.engine.rules.LaunchRejection;
import br.com.discstrike.engine.rules.LaunchRule;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.engine.rules.ScoringRule;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Stateless match rules: every operation takes a state and returns the next one. Clocks, draws and disc ids come
 * from the caller. Operations called in the wrong phase throw {@link IllegalStateException}, except launches,
 * which are player requests and are refused with a reason.
 */
public final class MatchEngine {

    private final PhysicsConfig physics;
    private final MatchRules rules;
    private final LaunchRule launchRule;
    private final ScoringRule scoringRule;

    public MatchEngine(PhysicsConfig physics, MatchRules rules) {
        this.physics = Objects.requireNonNull(physics, "physics");
        this.rules = Objects.requireNonNull(rules, "rules");
        this.launchRule = new LaunchRule(rules.table(), rules.launchLimits(), physics.maxLaunchSpeed());
        this.scoringRule = new ScoringRule(rules.table());
    }

    public MatchState start(Team starter) {
        RoundState round = RoundState.first(starter, rules.regularShotsPerTeam());
        return MatchState.playing(MatchPhase.AIMING, round, TeamTally.ZERO);
    }

    public LaunchOutcome launch(MatchState state, LaunchCommand command) {
        RoundState round = state.round();
        Optional<LaunchRejection> rejection = checkLaunch(state, command);
        if (rejection.isPresent()) {
            return new LaunchOutcome.Rejected(rejection.get());
        }
        if (round.discs().stream().anyMatch(disc -> disc.id().equals(command.discId()))) {
            throw new IllegalArgumentException("Disc id already on the table: " + command.discId());
        }
        DiscState disc = launchRule.launch(command, round.side(command.team()));
        return new LaunchOutcome.Accepted(
                MatchState.playing(MatchPhase.SIMULATING, round.withLaunch(disc), state.roundWins()));
    }

    /** Creates the simulation of the pending shot. The same state and configuration yield the same result. */
    public ShotSimulation simulate(MatchState state) {
        DiscState launched = launchedDisc(state);
        List<DiscState> discs = new ArrayList<>(state.round().discs());
        discs.add(launched);
        return new ShotSimulation(rules.table(), physics, discs, launched.id());
    }

    /** Applies a finished simulation of the pending shot. */
    public ShotOutcome settle(MatchState state, ShotSimulation simulation) {
        if (!launchedDisc(state).id().equals(simulation.launchedDiscId())) {
            throw new IllegalArgumentException("The simulation belongs to another shot");
        }
        return switch (simulation.status()) {
            case RUNNING -> throw new IllegalStateException("The simulation is still running");
            case UNSTABLE -> new ShotOutcome.Voided(voidShot(state));
            case SETTLED -> applyResult(state, simulation);
        };
    }

    /** The launch clock expired: the attempt is consumed and no disc is created. */
    public MatchState timeout(MatchState state) {
        requirePhase(state, MatchPhase.AIMING);
        return finishAttempt(state, state.round().withTimeout());
    }

    /** Marks a team as ready. The next round starts as soon as both teams are ready. */
    public MatchState markReady(MatchState state, Team team) {
        requirePhase(state, MatchPhase.ROUND_INTERVAL);
        Set<Team> readyTeams = EnumSet.of(team);
        readyTeams.addAll(state.readyTeams());
        if (readyTeams.size() == Team.values().length) {
            return startNextRound(state);
        }
        return new MatchState(state.phase(), state.round(), state.roundWins(), readyTeams, state.winner(),
                state.endReason());
    }

    /** Starts the next round, when the interval ends. */
    public MatchState startNextRound(MatchState state) {
        requirePhase(state, MatchPhase.ROUND_INTERVAL);
        RoundState next = state.round().next(rules.regularShotsPerTeam());
        return MatchState.playing(MatchPhase.AIMING, next, state.roundWins());
    }

    /** Ends the match because the other team gave up. */
    public MatchState resign(MatchState state, Team winner) {
        return abandon(state, EndReason.RESIGNED, Optional.of(winner));
    }

    /** @param winner team that stayed; empty when nobody did */
    public MatchState disconnect(MatchState state, Optional<Team> winner) {
        return abandon(state, EndReason.DISCONNECTED, winner);
    }

    private Optional<LaunchRejection> checkLaunch(MatchState state, LaunchCommand command) {
        RoundState round = state.round();
        if (state.phase() != MatchPhase.AIMING) {
            return Optional.of(LaunchRejection.MATCH_NOT_AIMING);
        }
        if (command.team() != round.turn()) {
            return Optional.of(LaunchRejection.WRONG_TURN);
        }
        return launchRule.check(command, round.side(command.team()), round.discs());
    }

    private ShotOutcome applyResult(MatchState state, ShotSimulation simulation) {
        RoundState round = state.round();
        Side redSide = round.redSide();
        List<DiscState> settled = simulation.settledDiscs();
        List<UUID> removedIds = settled.stream()
                .filter(disc -> scoringRule.mustBeRemoved(disc, redSide))
                .map(DiscState::id)
                .toList();
        List<DiscState> remaining = settled.stream()
                .filter(disc -> !scoringRule.mustBeRemoved(disc, redSide))
                .toList();
        RoundState scored = round.withResult(remaining, scoringRule.score(remaining, redSide));
        return new ShotOutcome.Settled(finishAttempt(state, scored), removedIds, simulation.metrics());
    }

    /** A shot being simulated has to be settled first. */
    private static MatchState abandon(MatchState state, EndReason reason, Optional<Team> winner) {
        if (state.phase() != MatchPhase.AIMING && state.phase() != MatchPhase.ROUND_INTERVAL) {
            throw new IllegalStateException("A match cannot be abandoned in phase " + state.phase());
        }
        return new MatchState(
                MatchPhase.ABANDONED, state.round(), state.roundWins(), Set.of(), winner, Optional.of(reason));
    }

    private static MatchState voidShot(MatchState state) {
        RoundState restored = state.round().withLaunchVoided();
        if (state.round().retryingShot()) {
            return new MatchState(MatchPhase.ABANDONED, restored, state.roundWins(), Set.of(), Optional.empty(),
                    Optional.of(EndReason.PHYSICS_FAILURE));
        }
        return MatchState.playing(MatchPhase.AIMING, restored, state.roundWins());
    }

    private MatchState finishAttempt(MatchState state, RoundState round) {
        if (!round.isComplete()) {
            return MatchState.playing(MatchPhase.AIMING, round.withNextTurn(), state.roundWins());
        }
        return round.score().leader()
                .map(roundWinner -> finishRound(state, round, roundWinner))
                .orElseGet(() -> MatchState.playing(
                        MatchPhase.AIMING, round.withTieBreakPair(), state.roundWins()));
    }

    private MatchState finishRound(MatchState state, RoundState round, Team roundWinner) {
        TeamTally roundWins = state.roundWins().plus(roundWinner, 1);
        if (roundWins.of(roundWinner) < rules.roundsToWin()) {
            return MatchState.playing(MatchPhase.ROUND_INTERVAL, round, roundWins);
        }
        return new MatchState(MatchPhase.FINISHED, round, roundWins, Set.of(), Optional.of(roundWinner),
                Optional.of(EndReason.ROUNDS_WON));
    }

    private static DiscState launchedDisc(MatchState state) {
        return state.round().launchedDisc()
                .orElseThrow(() -> new IllegalStateException("No shot is being simulated"));
    }

    private static void requirePhase(MatchState state, MatchPhase expected) {
        if (state.phase() != expected) {
            throw new IllegalStateException("Expected phase " + expected + " but was " + state.phase());
        }
    }
}

package br.com.discstrike.engine.match;

import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * State of one round.
 *
 * @param shotsUsed attempts consumed, including timeouts and the shot being simulated
 * @param shotLimit attempts allowed per team; grows by one for each tie-break pair
 * @param discs resting discs, as they were before any shot being simulated
 * @param launchedDisc disc of the shot being simulated
 * @param retryingShot whether the current attempt already failed to settle once
 */
public record RoundState(
        int number,
        Team starter,
        Side redSide,
        Team turn,
        TeamTally shotsUsed,
        int shotLimit,
        List<DiscState> discs,
        TeamTally score,
        Optional<DiscState> launchedDisc,
        boolean retryingShot) {

    public RoundState {
        Objects.requireNonNull(starter, "starter");
        Objects.requireNonNull(redSide, "redSide");
        Objects.requireNonNull(turn, "turn");
        Objects.requireNonNull(shotsUsed, "shotsUsed");
        Objects.requireNonNull(score, "score");
        Objects.requireNonNull(launchedDisc, "launchedDisc");
        discs = List.copyOf(discs);
        if (number < 1 || shotLimit < 1) {
            throw new IllegalArgumentException("Round number and shot limit must be positive");
        }
    }

    static RoundState first(Team starter, int shotLimit) {
        return start(1, starter, Side.LEFT, shotLimit);
    }

    /** Next round: teams change ends and the other team starts on an empty table. */
    RoundState next(int regularShotLimit) {
        return start(number + 1, starter.opponent(), redSide.opposite(), regularShotLimit);
    }

    Side side(Team team) {
        return team.side(redSide);
    }

    boolean isComplete() {
        return shotsUsed.red() >= shotLimit && shotsUsed.blue() >= shotLimit;
    }

    RoundState withLaunch(DiscState disc) {
        return new RoundState(number, starter, redSide, turn, shotsUsed.plus(turn, 1), shotLimit, discs, score,
                Optional.of(disc), retryingShot);
    }

    RoundState withLaunchVoided() {
        return new RoundState(number, starter, redSide, turn, shotsUsed.plus(turn, -1), shotLimit, discs, score,
                Optional.empty(), true);
    }

    RoundState withResult(List<DiscState> remainingDiscs, TeamTally newScore) {
        return new RoundState(number, starter, redSide, turn, shotsUsed, shotLimit, remainingDiscs, newScore,
                Optional.empty(), false);
    }

    RoundState withTimeout() {
        return new RoundState(number, starter, redSide, turn, shotsUsed.plus(turn, 1), shotLimit, discs, score,
                Optional.empty(), false);
    }

    RoundState withNextTurn() {
        return withTurn(turn.opponent(), shotLimit);
    }

    RoundState withTieBreakPair() {
        return withTurn(starter, shotLimit + 1);
    }

    private RoundState withTurn(Team nextTurn, int newShotLimit) {
        return new RoundState(number, starter, redSide, nextTurn, shotsUsed, newShotLimit, discs, score,
                launchedDisc, retryingShot);
    }

    private static RoundState start(int number, Team starter, Side redSide, int shotLimit) {
        return new RoundState(number, starter, redSide, starter, TeamTally.ZERO, shotLimit, List.of(), TeamTally.ZERO,
                Optional.empty(), false);
    }
}

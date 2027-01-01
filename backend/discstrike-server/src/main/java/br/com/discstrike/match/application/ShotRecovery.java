package br.com.discstrike.match.application;

import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.match.application.ShotRepository.PendingShot;
import br.com.discstrike.match.domain.Match;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finishes the accepted shots whose simulation was lost, because the server stopped or could not store the result.
 * The simulation starts again from the checkpoint of the shot, with the physics and the rules frozen in the match. A
 * shot this server cannot reproduce is blocked, with neither a result nor a change in the match.
 */
public final class ShotRecovery {

    /** Time for a shot just committed to reach its own simulation. */
    public static final Duration GRACE = Duration.ofSeconds(1);

    private static final Logger LOG = LoggerFactory.getLogger(ShotRecovery.class);

    private final ShotRepository shots;
    private final MatchRepository matches;
    private final MatchCoordinator coordinator;
    private final ShotRunner runner;
    private final PhysicsConfig physics;
    private final DueMatches<PendingShot> due;

    /** @param physics version implemented by this server */
    public ShotRecovery(
            ShotRepository shots, MatchRepository matches, MatchCoordinator coordinator, ShotRunner runner,
            PhysicsConfig physics, Clock clock, Executor executor) {
        this.shots = shots;
        this.matches = matches;
        this.coordinator = coordinator;
        this.runner = runner;
        this.physics = physics;
        this.due = new DueMatches<>(
                (after, limit) -> shots.findPending(clock.instant().minus(GRACE), after, limit),
                PendingShot::matchId, this::recover, executor);
    }

    /** Sends one batch of shots to the executor, without waiting. A failure to store is tried again later. */
    public void dispatchInterrupted() {
        due.dispatch();
    }

    private void recover(PendingShot pending) {
        try {
            runner.resume(pending.shotId(), checkpointOf(pending));
        } catch (UnreadableMatchException | UnrecoverableShotException exception) {
            block(pending, exception);
        }
    }

    private Match checkpointOf(PendingShot pending) {
        Match match = matches.findById(pending.matchId())
                .orElseThrow(() -> new MatchNotFoundException(pending.matchId()));
        if (match.state().phase() != MatchPhase.SIMULATING
                || match.stateVersion() != pending.acceptedStateVersion()) {
            throw new UnrecoverableShotException(match.id(), "it is not in the version created by the shot");
        }
        if (!match.physics().version().equals(physics.version())) {
            throw new UnrecoverableShotException(match.id(), "it needs the physics " + match.physics().version());
        }
        return match;
    }

    /** The shot may have been settled since it was found; then there is nothing to block. */
    private void block(PendingShot pending, RuntimeException cause) {
        if (coordinator.runExclusively(pending.matchId(), () -> shots.failRecovery(pending.shotId()))) {
            LOG.error("Shot {} of match {} needs manual recovery", pending.shotId(), pending.matchId(), cause);
        }
    }
}

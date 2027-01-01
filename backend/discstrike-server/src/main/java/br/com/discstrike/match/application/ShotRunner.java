package br.com.discstrike.match.application;

import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.domain.Departure;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchTransition;
import br.com.discstrike.match.domain.ShotSettlement;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Simulates accepted shots, as shown by a {@link ShotPlayback}, and stores their outcome. The simulation holds
 * neither the match nor a transaction. A shot that could not be settled stays accepted in the database, and
 * {@link ShotRecovery} resumes it.
 */
@Service
public class ShotRunner {

    private static final Logger LOG = LoggerFactory.getLogger(ShotRunner.class);

    private final MatchCoordinator coordinator;
    private final ShotRepository shots;
    private final AttendanceRepository attendances;
    private final MatchRules rules;
    private final Clock clock;
    private final ShotPlayback playback;
    private final Executor executor;
    /** Match of each shot queued or being simulated by this process. */
    private final Map<UUID, UUID> simulating = new ConcurrentHashMap<>();

    /** @param executor needs no queue limit: there is at most one pending shot per match */
    public ShotRunner(
            MatchCoordinator coordinator, ShotRepository shots, AttendanceRepository attendances, MatchRules rules,
            Clock clock, ShotPlayback playback, @Qualifier("simulationExecutor") Executor executor) {
        this.coordinator = coordinator;
        this.shots = shots;
        this.attendances = attendances;
        this.rules = rules;
        this.clock = clock;
        this.playback = playback;
        this.executor = executor;
    }

    /**
     * Sends the shot to the executor, without waiting. It never fails, because the shot is already accepted. A shot
     * this process is already simulating is not sent again.
     *
     * @param match committed with this shot
     */
    public void start(UUID shotId, Match match) {
        if (simulating.putIfAbsent(shotId, match.id()) != null) {
            return;
        }
        try {
            executor.execute(() -> runAccepted(shotId, match));
        } catch (RejectedExecutionException exception) {
            simulating.remove(shotId);
            LOG.error("No capacity to simulate shot {} of match {}; it stays accepted", shotId, match.id(), exception);
        }
    }

    /**
     * Simulates again a shot whose simulation was lost, in the current thread and without showing it: the players
     * already waited for it. Does nothing if this process is already simulating it.
     *
     * @param match checkpoint created by this shot
     * @throws UnrecoverableShotException if it cannot be simulated; any other failure may be temporary
     */
    void resume(UUID shotId, Match match) {
        if (simulating.putIfAbsent(shotId, match.id()) != null) {
            return;
        }
        try {
            run(shotId, match, ShotPlayback.IMMEDIATE);
        } finally {
            simulating.remove(shotId);
        }
    }

    /** Latest positions shown of the match, which belong to the shot named in them. */
    Optional<ShotFrame> latestFrame(UUID matchId) {
        return playback.latestFrame(matchId);
    }

    /** Whether a shot of the match is queued or being simulated by this process. */
    public boolean isSimulating(UUID matchId) {
        return simulating.containsValue(matchId);
    }

    /**
     * Applies a finished simulation, unless the match is no longer the simulated one or the shot is not the one
     * accepted in that version and still waiting for its result. A player who gave up or did not come back during
     * the simulation ends the match in the same change.
     *
     * @param simulated match the simulation started from
     * @return the transition, already committed; empty if the result came too late
     */
    Optional<MatchTransition> settle(UUID shotId, Match simulated, ShotSimulation simulation) {
        return coordinator.coordinate(simulated.id(), current -> {
            if (!current.isStillSimulating(simulated)
                    || !shots.isAccepted(simulated.id(), shotId, simulated.stateVersion())) {
                return Optional.empty();
            }
            Instant now = clock.instant();
            Optional<Departure> departure = attendances.find(current.id()).departure(now);
            ShotSettlement settlement = current.settle(shotId, simulation, departure, rules, now);
            shots.settle(settlement);
            return Optional.of(settlement.transition());
        });
    }

    private void runAccepted(UUID shotId, Match match) {
        try {
            run(shotId, match, playback);
        } catch (CancellationException exception) {
            LOG.info("The simulation of shot {} of match {} stopped with the server", shotId, match.id());
        } catch (RuntimeException exception) {
            LOG.error("Could not settle shot {} of match {}; it stays accepted", shotId, match.id(), exception);
        } finally {
            playback.finished(shotId, match.id());
            simulating.remove(shotId);
        }
    }

    private void run(UUID shotId, Match match, ShotPlayback pace) {
        if (settle(shotId, match, simulate(shotId, match, pace)).isEmpty()) {
            LOG.warn("Ignored a late result of shot {} of match {}", shotId, match.id());
        }
    }

    private ShotSimulation simulate(UUID shotId, Match match, ShotPlayback pace) {
        try {
            ShotSimulation simulation = match.engine(rules).simulate(match.state());
            pace.play(shotId, match, simulation);
            return simulation;
        } catch (CancellationException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new UnrecoverableShotException(match.id(), exception);
        }
    }
}

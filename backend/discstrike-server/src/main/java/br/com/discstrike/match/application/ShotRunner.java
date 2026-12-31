package br.com.discstrike.match.application;

import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.domain.Departure;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchTransition;
import br.com.discstrike.match.domain.ShotSettlement;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Simulates accepted shots and stores their outcome. The simulation holds neither the match nor a transaction. A
 * shot that could not be settled stays accepted in the database, to be recovered from its checkpoint.
 */
@Service
public class ShotRunner {

    private static final Logger LOG = LoggerFactory.getLogger(ShotRunner.class);

    private final MatchCoordinator coordinator;
    private final ShotRepository shots;
    private final AttendanceRepository attendances;
    private final MatchRules rules;
    private final Clock clock;
    private final Executor executor;

    /** @param executor needs no queue limit: there is at most one pending shot per match */
    public ShotRunner(
            MatchCoordinator coordinator, ShotRepository shots, AttendanceRepository attendances, MatchRules rules,
            Clock clock,
            @Qualifier("applicationTaskExecutor") Executor executor) {
        this.coordinator = coordinator;
        this.shots = shots;
        this.attendances = attendances;
        this.rules = rules;
        this.clock = clock;
        this.executor = executor;
    }

    /**
     * Sends the shot to the executor, without waiting. It never fails, because the shot is already accepted.
     *
     * @param simulating match committed with this shot
     */
    public void start(UUID shotId, Match simulating) {
        try {
            executor.execute(() -> run(shotId, simulating));
        } catch (RejectedExecutionException exception) {
            LOG.error("No capacity to simulate shot {} of match {}; it stays accepted", shotId, simulating.id(),
                    exception);
        }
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

    private void run(UUID shotId, Match simulating) {
        try {
            ShotSimulation simulation = simulating.engine(rules).simulate(simulating.state());
            simulation.runToEnd();
            if (settle(shotId, simulating, simulation).isEmpty()) {
                LOG.warn("Ignored a late result of shot {} of match {}", shotId, simulating.id());
            }
        } catch (RuntimeException exception) {
            LOG.error("Could not settle shot {} of match {}; it stays accepted", shotId, simulating.id(), exception);
        }
    }
}

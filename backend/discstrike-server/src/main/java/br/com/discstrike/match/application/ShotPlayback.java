package br.com.discstrike.match.application;

import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.match.domain.Match;
import java.util.Optional;
import java.util.UUID;

/** How a simulation runs to its end. It decides only the pace: the result is always the same. */
public interface ShotPlayback {

    /** As fast as possible and with nothing to watch. */
    ShotPlayback IMMEDIATE = (_, _, simulation) -> simulation.runToEnd();

    /**
     * Runs the simulation to its end in the current thread.
     *
     * @param match committed with this shot
     * @throws java.util.concurrent.CancellationException if the server is stopping
     */
    void play(UUID shotId, Match match, ShotSimulation simulation);

    /** What is being shown now of the match, if anything. */
    default Optional<ShotFrame> latestFrame(UUID matchId) {
        return Optional.empty();
    }

    /** The shot is over, or its simulation was lost: there is nothing else to show. */
    default void finished(UUID shotId, UUID matchId) {}
}

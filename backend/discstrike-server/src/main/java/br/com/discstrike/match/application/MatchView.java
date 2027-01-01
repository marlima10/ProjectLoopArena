package br.com.discstrike.match.application;

import br.com.discstrike.match.domain.Match;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Official match in one version.
 *
 * @param simulation present only while a shot waits for its result; the discs of the match are then the ones of the
 *     checkpoint, from before the shot, and not their current positions
 */
public record MatchView(Match match, Optional<Simulation> simulation) {

    public MatchView {
        Objects.requireNonNull(match, "match");
        Objects.requireNonNull(simulation, "simulation");
    }

    public enum SimulationStatus {
        RUNNING,
        /** The simulation was lost and will start again from the checkpoint. */
        RECOVERING,
        /** This server cannot reproduce the shot; the match waits for manual recovery. */
        FAILED_RECOVERY
    }

    /**
     * @param acceptedAt when the shot and the checkpoint were stored
     * @param latestFrame current positions; empty before the first frame and while nobody simulates the shot
     */
    public record Simulation(
            UUID shotId, SimulationStatus status, Instant acceptedAt, Optional<ShotFrame> latestFrame) {}
}

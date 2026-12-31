package br.com.discstrike.match.domain;

import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.engine.physics.ShotMetrics;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Official result of a launch.
 *
 * @param discs resting discs that stay on the table
 * @param score points of the round after this shot
 * @param removedDiscIds discs taken off the table by the rules
 */
public record ShotResult(List<DiscState> discs, TeamTally score, List<UUID> removedDiscIds, ShotMetrics metrics) {

    public ShotResult {
        discs = List.copyOf(discs);
        Objects.requireNonNull(score, "score");
        removedDiscIds = List.copyOf(removedDiscIds);
        Objects.requireNonNull(metrics, "metrics");
    }
}

package br.com.discstrike.engine.rules;

import br.com.discstrike.engine.model.Team;
import java.util.Objects;
import java.util.UUID;

/**
 * Launch intention in public units. Values are not trusted until {@link LaunchRule} validates them.
 *
 * @param angleDeg angle relative to the attack direction; positive points down
 */
public record LaunchCommand(
        UUID discId, Team team, double xMm, double yMm, double angleDeg, double powerPct, double spinDegPerSec) {

    public LaunchCommand {
        Objects.requireNonNull(discId, "discId");
        Objects.requireNonNull(team, "team");
    }
}

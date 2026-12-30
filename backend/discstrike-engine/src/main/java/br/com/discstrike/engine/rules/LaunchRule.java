package br.com.discstrike.engine.rules;

import br.com.discstrike.engine.geometry.TableGeometry;
import br.com.discstrike.engine.geometry.Units;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Side;
import java.util.List;
import java.util.Optional;

/** Validates launch parameters and turns a valid command into a moving disc. */
public final class LaunchRule {

    /** Absorbs floating-point rounding so that the exact clearance is accepted; far below the input precision. */
    private static final double ROUNDING_TOLERANCE_MM = 1e-6;

    private final TableGeometry table;
    private final LaunchLimits limits;
    private final double maxLaunchSpeed;

    public LaunchRule(TableGeometry table, LaunchLimits limits, double maxLaunchSpeed) {
        this.table = table;
        this.limits = limits;
        this.maxLaunchSpeed = maxLaunchSpeed;
    }

    /** Returns the reason to refuse the command, or empty when it is legal. All limits are inclusive. */
    public Optional<LaunchRejection> check(LaunchCommand command, Side side, List<DiscState> discs) {
        if (!hasValidParameters(command)) {
            return Optional.of(LaunchRejection.INVALID_PARAMETER);
        }
        if (!isInsideLaunchZone(command, side)) {
            return Optional.of(LaunchRejection.INVALID_POSITION);
        }
        if (discs.stream().anyMatch(disc -> isTooClose(command, disc))) {
            return Optional.of(LaunchRejection.DISC_OVERLAP);
        }
        return Optional.empty();
    }

    /** Creates the moving disc for a command already accepted by {@link #check}. */
    public DiscState launch(LaunchCommand command, Side side) {
        double angle = Units.degreesToRadians(command.angleDeg());
        double speed = command.powerPct() / 100 * maxLaunchSpeed;
        double forward = StrictMath.cos(angle) * speed;
        return new DiscState(
                command.discId(),
                command.team(),
                Units.mmToCm(command.xMm()),
                Units.mmToCm(command.yMm()),
                side == Side.LEFT ? forward : -forward,
                StrictMath.sin(angle) * speed,
                side == Side.LEFT ? 0 : Math.PI,
                Units.degreesToRadians(command.spinDegPerSec()));
    }

    // NaN fails every range comparison, so non-finite values are refused here as well.
    private boolean hasValidParameters(LaunchCommand command) {
        return Math.abs(command.angleDeg()) <= limits.maxAngleDeg()
                && command.powerPct() >= limits.minPowerPct()
                && command.powerPct() <= limits.maxPowerPct()
                && Math.abs(command.spinDegPerSec()) <= limits.maxSpinDegPerSec();
    }

    private boolean isInsideLaunchZone(LaunchCommand command, Side side) {
        double radius = Units.cmToMm(table.discRadius());
        double depth = side == Side.LEFT ? command.xMm() : Units.cmToMm(table.width()) - command.xMm();
        return depth >= radius
                && depth <= Units.cmToMm(table.launchZoneDepth()) - radius
                && command.yMm() >= radius
                && command.yMm() <= Units.cmToMm(table.height()) - radius;
    }

    private boolean isTooClose(LaunchCommand command, DiscState disc) {
        double dx = Units.cmToMm(disc.x()) - command.xMm();
        double dy = Units.cmToMm(disc.y()) - command.yMm();
        double required = 2 * Units.cmToMm(table.discRadius()) + limits.clearanceMm();
        return Math.sqrt(dx * dx + dy * dy) < required - ROUNDING_TOLERANCE_MM;
    }
}

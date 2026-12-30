package br.com.discstrike.engine.rules;

/**
 * Inclusive limits accepted in a {@link LaunchCommand}, in public units.
 *
 * @param clearanceMm free gap required between the new disc and the others
 */
public record LaunchLimits(
        double maxAngleDeg, double minPowerPct, double maxPowerPct, double maxSpinDegPerSec, double clearanceMm) {

    public LaunchLimits {
        if (!(maxAngleDeg > 0 && maxAngleDeg < 90)) {
            throw new IllegalArgumentException("Angle limit must point towards the opponent");
        }
        if (!(minPowerPct > 0 && minPowerPct <= maxPowerPct && maxPowerPct <= 100)) {
            throw new IllegalArgumentException("Power limits must be ordered percentages");
        }
        if (!(maxSpinDegPerSec >= 0) || !Double.isFinite(maxSpinDegPerSec)
                || !(clearanceMm >= 0) || !Double.isFinite(clearanceMm)) {
            throw new IllegalArgumentException("Spin limit and clearance must be finite and not negative");
        }
    }
}

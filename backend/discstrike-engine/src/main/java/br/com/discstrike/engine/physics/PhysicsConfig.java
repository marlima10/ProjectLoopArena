package br.com.discstrike.engine.physics;

import br.com.discstrike.engine.geometry.Units;
import java.util.Objects;

/**
 * Versioned physics parameters, frozen for a whole match. Lengths in cm, angles in radians, time in seconds.
 *
 * @param settleTicks consecutive quiet ticks required to consider the table stable
 * @param maxTicks safety limit after which a shot is declared unstable
 */
public record PhysicsConfig(
        String version,
        int ticksPerSecond,
        int solverPasses,
        double linearDeceleration,
        double angularDeceleration,
        double wallRestitution,
        double discRestitution,
        double contactFriction,
        double maxLaunchSpeed,
        double restSpeed,
        double restSpin,
        int settleTicks,
        int maxTicks) {

    public PhysicsConfig {
        Objects.requireNonNull(version, "version");
        requirePositive(ticksPerSecond, "ticksPerSecond");
        requirePositive(solverPasses, "solverPasses");
        requirePositive(settleTicks, "settleTicks");
        requirePositive(maxTicks, "maxTicks");
        requirePositive(maxLaunchSpeed, "maxLaunchSpeed");
        requirePositive(restSpeed, "restSpeed");
        requirePositive(restSpin, "restSpin");
        requireNotNegative(linearDeceleration, "linearDeceleration");
        requireNotNegative(angularDeceleration, "angularDeceleration");
        requireNotNegative(contactFriction, "contactFriction");
        requireRatio(wallRestitution, "wallRestitution");
        requireRatio(discRestitution, "discRestitution");
    }

    /** Baseline ported from simulator 0.3: 180 ticks/s, rest held for more than 0.15 s, limit of 30 s. */
    public static PhysicsConfig java1() {
        return new PhysicsConfig(
                "java-1", 180, 3, 95, Units.degreesToRadians(170), 0.78, 0.92, 0.12, 265, 0.08, 0.015, 28, 5_400);
    }

    public double tickSeconds() {
        return 1.0 / ticksPerSecond;
    }

    private static void requirePositive(double value, String name) {
        if (!(value > 0) || !Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be positive and finite");
        }
    }

    private static void requireNotNegative(double value, String name) {
        if (!(value >= 0) || !Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite and not negative");
        }
    }

    private static void requireRatio(double value, String name) {
        if (!(value >= 0 && value <= 1)) {
            throw new IllegalArgumentException(name + " must be between 0 and 1");
        }
    }
}

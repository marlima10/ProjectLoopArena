package br.com.discstrike.engine.geometry;

import br.com.discstrike.engine.model.Side;
import java.util.List;

/**
 * Playing surface in cm. The origin is the upper-left corner; x grows to the right and y grows down.
 *
 * @param targetOffset distance from each end to the centre of its target
 * @param rings scoring rings ordered from the innermost to the outermost
 */
public record TableGeometry(
        double width,
        double height,
        double discRadius,
        double launchZoneDepth,
        double targetOffset,
        List<ScoringRing> rings) {

    public TableGeometry {
        requirePositive(width, "width");
        requirePositive(height, "height");
        requirePositive(discRadius, "discRadius");
        requirePositive(launchZoneDepth, "launchZoneDepth");
        requirePositive(targetOffset, "targetOffset");
        rings = List.copyOf(rings);
        if (launchZoneDepth < 2 * discRadius || height < 2 * discRadius || width < 2 * launchZoneDepth) {
            throw new IllegalArgumentException("Discs must fit inside two separate launch zones");
        }
        for (int i = 1; i < rings.size(); i++) {
            if (rings.get(i).radius() <= rings.get(i - 1).radius()) {
                throw new IllegalArgumentException("Scoring rings must be ordered from the innermost outwards");
            }
        }
    }

    /** Proposed DS-M01 table with DS-L01 discs. */
    public static TableGeometry dsM01() {
        return new TableGeometry(254, 127, 3.5, 25, 70, List.of(
                new ScoringRing(8, 5),
                new ScoringRing(20, 3),
                new ScoringRing(30, 2),
                new ScoringRing(40, 1)));
    }

    public double targetX(Side side) {
        return side == Side.LEFT ? targetOffset : width - targetOffset;
    }

    public double targetY() {
        return height / 2;
    }

    /** Whether a disc centre lies in the launch zone of {@code side}, limit included. */
    public boolean isCentreInLaunchZone(double x, Side side) {
        return side == Side.LEFT ? x <= launchZoneDepth : x >= width - launchZoneDepth;
    }

    private static void requirePositive(double value, String name) {
        if (!(value > 0) || !Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be positive and finite");
        }
    }
}

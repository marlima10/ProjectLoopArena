package br.com.discstrike.engine.geometry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TableGeometryTest {

    private static final List<ScoringRing> RINGS = List.of(new ScoringRing(8, 5));

    @Test
    void convertsPublicUnitsExplicitly() {
        assertThat(Units.mmToCm(2540)).isEqualTo(254);
        assertThat(Units.cmToMm(3.5)).isEqualTo(35);
        assertThat(Units.degreesToRadians(180)).isEqualTo(Math.PI);
        assertThat(Units.radiansToDegrees(Math.PI / 2)).isCloseTo(90, within(1e-12));
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, -1, Double.NaN, Double.POSITIVE_INFINITY})
    void refusesInvalidDimensions(double width) {
        assertThatIllegalArgumentException().isThrownBy(() -> new TableGeometry(width, 127, 3.5, 25, 70, RINGS));
    }

    @Test
    void refusesLaunchZonesThatOverlapOrCannotHoldADisc() {
        assertThatIllegalArgumentException().isThrownBy(() -> new TableGeometry(40, 127, 3.5, 25, 20, RINGS));
        assertThatIllegalArgumentException().isThrownBy(() -> new TableGeometry(254, 127, 3.5, 6, 70, RINGS));
    }

    @Test
    void refusesInvalidRings() {
        List<ScoringRing> unordered = List.of(new ScoringRing(20, 3), new ScoringRing(8, 5));
        assertThatIllegalArgumentException().isThrownBy(() -> new TableGeometry(254, 127, 3.5, 25, 70, unordered));
        assertThatIllegalArgumentException().isThrownBy(() -> new ScoringRing(0, 5));
        assertThatIllegalArgumentException().isThrownBy(() -> new ScoringRing(8, 0));
    }
}

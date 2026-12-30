package br.com.discstrike.engine.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

import br.com.discstrike.engine.geometry.TableGeometry;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LaunchRuleTest {

    private final LaunchRule rule = new LaunchRule(
            TableGeometry.dsM01(), new LaunchLimits(88, 3, 100, 360, 0.5), 265);

    @ParameterizedTest
    @CsvSource({
        "LEFT, 35, 35", "LEFT, 215, 1235", "RIGHT, 2505, 35", "RIGHT, 2325, 1235"})
    void acceptsTheExactLimitsOfTheLaunchZone(Side side, double xMm, double yMm) {
        assertThat(rule.check(command(xMm, yMm, 0, 50, 0), side, List.of())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "LEFT, 34.999, 635", "LEFT, 215.001, 635", "LEFT, 125, 34.999", "LEFT, 125, 1235.001",
        "RIGHT, 2505.001, 635", "RIGHT, 2324.999, 635", "RIGHT, 125, 635",
        "LEFT, NaN, 635", "LEFT, 125, Infinity"})
    void refusesPositionsOutsideTheLaunchZone(Side side, double xMm, double yMm) {
        assertThat(rule.check(command(xMm, yMm, 0, 50, 0), side, List.of()))
                .contains(LaunchRejection.INVALID_POSITION);
    }

    @ParameterizedTest
    @CsvSource({"-88, 3, -360", "88, 100, 360"})
    void acceptsTheExactParameterLimits(double angle, double power, double spin) {
        assertThat(rule.check(command(125, 635, angle, power, spin), Side.LEFT, List.of())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "88.001, 50, 0", "-88.001, 50, 0", "0, 2.999, 0", "0, 100.001, 0", "0, 50, 360.001", "0, 50, -360.001",
        "NaN, 50, 0", "0, NaN, 0", "0, 50, NaN", "Infinity, 50, 0", "0, Infinity, 0"})
    void refusesParametersOutOfRange(double angle, double power, double spin) {
        assertThat(rule.check(command(125, 635, angle, power, spin), Side.LEFT, List.of()))
                .contains(LaunchRejection.INVALID_PARAMETER);
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 101, 333, 635, 777, 1000, 1163})
    @DisplayName("discs need 70.5 mm between centres, limit included")
    void refusesOverlappingDiscs(int otherYMm) {
        List<DiscState> discs = List.of(DiscState.atRest(UUID.randomUUID(), Team.BLUE, 12.5, otherYMm / 10.0));

        assertThat(rule.check(command(125, otherYMm + 70.499, 0, 50, 0), Side.LEFT, discs))
                .contains(LaunchRejection.DISC_OVERLAP);
        assertThat(rule.check(command(125, otherYMm + 70.5, 0, 50, 0), Side.LEFT, discs)).isEmpty();
        assertThat(rule.check(command(125, otherYMm + 70.501, 0, 50, 0), Side.LEFT, discs)).isEmpty();
    }

    @Test
    void launchesTowardsTheOpponentFromEitherSide() {
        LaunchCommand command = command(125, 635, 30, 50, 180);

        DiscState fromLeft = rule.launch(command, Side.LEFT);
        DiscState fromRight = rule.launch(command, Side.RIGHT);

        // 50% of 265 cm/s at 30°: 114.7484 along the table and 66.25 down.
        assertThat(fromLeft.vx()).isCloseTo(114.7484, within(1e-4));
        assertThat(fromRight.vx()).isCloseTo(-114.7484, within(1e-4));
        assertThat(fromLeft.vy()).isCloseTo(66.25, within(1e-9));
        assertThat(fromRight.vy()).isCloseTo(66.25, within(1e-9));
        assertThat(fromLeft.omega()).isCloseTo(Math.PI, within(1e-12));
        assertThat(fromLeft.theta()).isZero();
        assertThat(fromRight.theta()).isEqualTo(Math.PI);
        assertThat(fromLeft.x()).isEqualTo(12.5);
    }

    @Test
    void refusesInvalidLimits() {
        assertThatIllegalArgumentException().isThrownBy(() -> new LaunchLimits(90, 3, 100, 360, 0.5));
        assertThatIllegalArgumentException().isThrownBy(() -> new LaunchLimits(88, 0, 100, 360, 0.5));
        assertThatIllegalArgumentException().isThrownBy(() -> new LaunchLimits(88, 50, 40, 360, 0.5));
        assertThatIllegalArgumentException().isThrownBy(() -> new LaunchLimits(88, 3, 101, 360, 0.5));
        assertThatIllegalArgumentException().isThrownBy(() -> new LaunchLimits(88, 3, 100, Double.NaN, 0.5));
        assertThatIllegalArgumentException().isThrownBy(() -> new LaunchLimits(88, 3, 100, 360, -0.5));
    }

    private static LaunchCommand command(double xMm, double yMm, double angle, double power, double spin) {
        return new LaunchCommand(new UUID(0, 9), Team.RED, xMm, yMm, angle, power, spin);
    }
}

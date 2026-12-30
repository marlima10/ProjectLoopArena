package br.com.discstrike.engine.physics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.within;

import br.com.discstrike.engine.geometry.TableGeometry;
import br.com.discstrike.engine.geometry.Units;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Team;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ShotSimulationTest {

    private static final TableGeometry TABLE = TableGeometry.dsM01();
    private static final PhysicsConfig CONFIG = PhysicsConfig.java1();
    private static final UUID LAUNCHED = new UUID(0, 1);
    private static final double CENTRE_Y = 63.5;

    @Test
    @DisplayName("PHY-01: a straight shot travels v²/2a, without sideways drift or spin")
    void straightShotStopsByDeceleration() {
        ShotSimulation simulation = simulate(CONFIG, moving(12.5, CENTRE_Y, 185.5, 0, 0));

        assertThat(simulation.runToEnd()).isEqualTo(SimulationStatus.SETTLED);

        DiscState disc = simulation.settledDiscs().getFirst();
        // 185.5² / (2 × 95) = 181.107 cm; the fixed step may shorten it by at most half a tick of travel.
        assertThat(disc.x() - 12.5).isCloseTo(181.107, within(0.52));
        assertThat(disc.y()).isEqualTo(CENTRE_Y);
        assertThat(disc.theta()).isZero();
        assertThat(simulation.metrics().distance()).isCloseTo(disc.x() - 12.5, within(1e-9));
        assertThat(simulation.metrics().bounces()).isZero();
        assertThat(simulation.metrics().hits()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"7.95, 0, 0", "265, 0, 360", "265, 0, -360", "0, 265, 360", "187.4, -187.4, -360"})
    @DisplayName("PHY-02: extreme launches stay finite, inside the table and settle")
    void extremeShotsSettleInsideTheTable(double vx, double vy, double spinDeg) {
        ShotSimulation simulation = simulate(
                CONFIG, moving(12.5, CENTRE_Y, vx, vy, Units.degreesToRadians(spinDeg)));

        while (simulation.advance() == SimulationStatus.RUNNING) {
            assertThat(simulation.frame()).allSatisfy(ShotSimulationTest::assertInsideTable);
        }

        assertThat(simulation.status()).isEqualTo(SimulationStatus.SETTLED);
        assertThat(simulation.settledDiscs()).allSatisfy(disc -> {
            assertThat(disc.vx()).isZero();
            assertThat(disc.vy()).isZero();
            assertThat(disc.omega()).isZero();
        });
    }

    @Test
    @DisplayName("PHY-03: an elastic head-on collision swaps the velocities")
    void elasticHeadOnCollisionSwapsVelocities() {
        PhysicsConfig elastic = frictionless(1, 0);
        ShotSimulation simulation = simulate(
                elastic, moving(100, CENTRE_Y, 90, 0, 0), resting(2, 108, CENTRE_Y));

        advance(simulation, 10);

        DiscState launched = simulation.frame().get(0);
        DiscState struck = simulation.frame().get(1);
        assertThat(launched.vx()).isCloseTo(0, within(1e-9));
        assertThat(struck.vx()).isCloseTo(90, within(1e-9));
        assertThat(struck.vy()).isCloseTo(0, within(1e-9));
    }

    @Test
    @DisplayName("PHY-03: restitution limits the separation speed and momentum is preserved")
    void restitutionLimitsSeparationSpeed() {
        ShotSimulation simulation = simulate(
                frictionless(0.92, 0), moving(100, CENTRE_Y, 100, 0, 0), resting(2, 108, CENTRE_Y));

        advance(simulation, 10);

        assertThat(simulation.frame().get(0).vx()).isCloseTo(4, within(1e-9));
        assertThat(simulation.frame().get(1).vx()).isCloseTo(96, within(1e-9));
    }

    @Test
    @DisplayName("PHY-04: a wall bounce transfers at most the friction limit and creates spin")
    void wallBounceTransfersLimitedTangentialImpulse() {
        // Normal impulse: 1.78 × 100 = 178; friction limit: 0.12 × 178 = 21.36.
        ShotSimulation simulation = simulate(frictionless(0.92, 0.12), moving(127, 4, 200, -100, 0));

        advance(simulation, 2);

        DiscState disc = simulation.frame().getFirst();
        assertThat(disc.vy()).isCloseTo(78, within(1e-9));
        assertThat(disc.vx()).isCloseTo(178.64, within(1e-9));
        assertThat(Math.abs(disc.omega())).isCloseTo(21.36 / (0.5 * 3.5), within(1e-9));
    }

    @Test
    @DisplayName("PHY-04: an oblique contact spins both discs and never adds energy")
    void obliqueContactTransfersSpinWithoutAddingEnergy() {
        ShotSimulation simulation = simulate(
                frictionless(0.92, 0.12), moving(100, 60, 200, 0, 0), resting(2, 108, CENTRE_Y));
        double initialEnergy = energy(simulation.frame());

        advance(simulation, 10);

        List<DiscState> discs = simulation.frame();
        assertThat(discs).allSatisfy(disc -> assertThat(disc.omega()).isNotZero());
        assertThat(discs.get(0).vx() + discs.get(1).vx()).isCloseTo(200, within(1e-9));
        assertThat(discs.get(0).vy() + discs.get(1).vy()).isCloseTo(0, within(1e-9));
        assertThat(energy(discs)).isLessThan(initialEnergy);
    }

    @Test
    @DisplayName("PHY-05: coincident discs separate along a fixed direction")
    void coincidentDiscsSeparateDeterministically() {
        ShotSimulation simulation = simulate(
                CONFIG, resting(1, 100, CENTRE_Y), resting(2, 100, CENTRE_Y));

        simulation.runToEnd();

        List<DiscState> discs = simulation.settledDiscs();
        assertThat(discs.get(0).x()).isCloseTo(96.5, within(0.001));
        assertThat(discs.get(1).x()).isCloseTo(103.5, within(0.001));
        assertThat(discs).allSatisfy(disc -> assertThat(disc.y()).isEqualTo(CENTRE_Y));
    }

    @Test
    @DisplayName("PHY-05: a strong shot into a corner cluster keeps every disc inside and apart")
    void cornerClusterStaysInsideTheTable() {
        List<DiscState> discs = new ArrayList<>();
        discs.add(moving(200, 80, 185, 185, 6));
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                discs.add(resting(2 + row * 3 + column, 250.5 - column * 7.05, 123.5 - row * 7.05));
            }
        }
        ShotSimulation simulation = new ShotSimulation(TABLE, CONFIG, discs, LAUNCHED);

        assertThat(simulation.runToEnd()).isEqualTo(SimulationStatus.SETTLED);

        List<DiscState> settled = simulation.settledDiscs();
        assertThat(simulation.metrics().hits()).isPositive();
        assertThat(settled).allSatisfy(ShotSimulationTest::assertInsideTable);
        for (int i = 0; i < settled.size(); i++) {
            for (int j = i + 1; j < settled.size(); j++) {
                assertThat(distance(settled.get(i), settled.get(j))).isGreaterThan(6.99);
            }
        }
    }

    @Test
    @DisplayName("PHY-06: replaying the same input gives exactly the same result")
    void replayIsIdentical() {
        DiscState[] discs = {
            moving(12.5, 60, 240, 20, 4), resting(2, 90, 63), resting(3, 98, 66), resting(4, 184, CENTRE_Y)};
        ShotSimulation first = simulate(CONFIG, discs);
        ShotSimulation second = simulate(CONFIG, discs);

        first.runToEnd();
        second.runToEnd();

        assertThat(second.settledDiscs()).isEqualTo(first.settledDiscs());
        assertThat(second.metrics()).isEqualTo(first.metrics());
        assertThat(second.tick()).isEqualTo(first.tick());
    }

    @Test
    @DisplayName("PHY-08: a shot that never settles is reported at the tick limit, without a result")
    void unstableShotHasNoResult() {
        ShotSimulation simulation = simulate(frictionless(1, 0), moving(12.5, CENTRE_Y, 100, 0, 0));

        assertThat(simulation.runToEnd()).isEqualTo(SimulationStatus.UNSTABLE);

        assertThat(simulation.tick()).isEqualTo(5_400);
        assertThatIllegalStateException().isThrownBy(simulation::settledDiscs);
        assertThatIllegalStateException().isThrownBy(simulation::metrics);
    }

    @Test
    void hasNoOfficialResultWhileRunning() {
        ShotSimulation simulation = simulate(CONFIG, moving(12.5, CENTRE_Y, 100, 0, 0));

        assertThat(simulation.advance()).isEqualTo(SimulationStatus.RUNNING);

        assertThatIllegalStateException().isThrownBy(simulation::settledDiscs);
    }

    @Test
    void doesNotAdvanceAfterSettling() {
        ShotSimulation simulation = simulate(CONFIG, moving(12.5, CENTRE_Y, 50, 0, 0));
        simulation.runToEnd();
        int lastTick = simulation.tick();
        List<DiscState> settled = simulation.settledDiscs();

        assertThat(simulation.advance()).isEqualTo(SimulationStatus.SETTLED);

        assertThat(simulation.tick()).isEqualTo(lastTick);
        assertThat(simulation.settledDiscs()).isEqualTo(settled);
    }

    @Test
    void requiresTheLaunchedDiscExactlyOnce() {
        assertThatIllegalArgumentException().isThrownBy(() -> simulate(CONFIG, resting(2, 100, 60)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> simulate(CONFIG, resting(1, 100, 60), resting(1, 120, 60)));
    }

    @Test
    void refusesInvalidPhysicsParameters() {
        assertThatIllegalArgumentException().isThrownBy(() -> config(0, -1, 1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> config(0, 0, 1.1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> config(0, 0, 1, Double.NaN));
        assertThatIllegalArgumentException().isThrownBy(() -> new PhysicsConfig(
                "test", 0, 3, 95, 3, 0.78, 0.92, 0.12, 265, 0.08, 0.015, 28, 5_400));
    }

    private static ShotSimulation simulate(PhysicsConfig config, DiscState... discs) {
        return new ShotSimulation(TABLE, config, List.of(discs), LAUNCHED);
    }

    private static void advance(ShotSimulation simulation, int ticks) {
        for (int i = 0; i < ticks; i++) {
            simulation.advance();
        }
    }

    private static PhysicsConfig frictionless(double discRestitution, double contactFriction) {
        return config(0, 0, discRestitution, contactFriction);
    }

    private static PhysicsConfig config(
            double linearDeceleration, double angularDeceleration, double discRestitution, double contactFriction) {
        return new PhysicsConfig("test", 180, 3, linearDeceleration, angularDeceleration, 0.78, discRestitution,
                contactFriction, 265, 0.08, 0.015, 28, 5_400);
    }

    private static DiscState moving(double x, double y, double vx, double vy, double omega) {
        return new DiscState(LAUNCHED, Team.RED, x, y, vx, vy, 0, omega);
    }

    private static DiscState resting(long id, double x, double y) {
        return DiscState.atRest(new UUID(0, id), Team.BLUE, x, y);
    }

    private static void assertInsideTable(DiscState disc) {
        assertThat(disc.x()).isBetween(3.5 - 0.01, 250.5 + 0.01);
        assertThat(disc.y()).isBetween(3.5 - 0.01, 123.5 + 0.01);
    }

    private static double distance(DiscState a, DiscState b) {
        return Math.hypot(a.x() - b.x(), a.y() - b.y());
    }

    private static double energy(List<DiscState> discs) {
        double inertia = 0.5 * 3.5 * 3.5;
        return discs.stream()
                .mapToDouble(d -> d.vx() * d.vx() + d.vy() * d.vy() + inertia * d.omega() * d.omega())
                .sum();
    }
}

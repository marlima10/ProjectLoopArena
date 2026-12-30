package br.com.discstrike.engine.parity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import br.com.discstrike.engine.geometry.TableGeometry;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.physics.ShotMetrics;
import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.physics.SimulationStatus;
import br.com.discstrike.engine.rules.LaunchCommand;
import br.com.discstrike.engine.rules.LaunchRule;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.engine.rules.ScoringRule;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Compares the engine with shots recorded from simulator 0.3 by {@code src/test/parity/generate-fixtures.mjs}.
 * Each shot starts from the recorded table, so a difference in one shot does not leak into the next.
 */
class SimulatorParityTest {

    /** The test plan accepts 1 mm; the port is expected to stay far below that (1 µm). */
    private static final double TOLERANCE_CM = 0.0001;
    private static final int CHECKPOINT_TICK = 45;

    private static final MatchRules RULES = MatchRules.digital03();
    private static final TableGeometry TABLE = RULES.table();
    private static final PhysicsConfig CONFIG = PhysicsConfig.java1();

    @ParameterizedTest(name = "{0}")
    @MethodSource("recordedShots")
    @DisplayName("PHY-07: matches simulator 0.3")
    void matchesTheSimulator(RecordedShot shot) {
        LaunchRule launchRule = new LaunchRule(TABLE, RULES.launchLimits(), CONFIG.maxLaunchSpeed());
        ScoringRule scoringRule = new ScoringRule(TABLE);
        Side side = shot.launch.team().side(shot.redSide);
        assertThat(launchRule.check(shot.launch, side, shot.initialDiscs)).isEmpty();
        List<DiscState> discs = new ArrayList<>(shot.initialDiscs);
        discs.add(launchRule.launch(shot.launch, side));
        ShotSimulation simulation = new ShotSimulation(TABLE, CONFIG, discs, shot.launch.discId());

        while (simulation.advance() == SimulationStatus.RUNNING) {
            if (simulation.tick() == CHECKPOINT_TICK) {
                assertSameDiscs(simulation.frame(), shot.checkpointDiscs);
            }
        }

        assertThat(simulation.status()).isEqualTo(SimulationStatus.SETTLED);
        assertThat(simulation.tick()).isEqualTo(shot.ticks);
        assertSameDiscs(simulation.settledDiscs(), shot.finalDiscs);
        assertThat(simulation.metrics().distance()).isCloseTo(shot.metrics.distance(), within(TOLERANCE_CM));
        assertThat(simulation.metrics().bounces()).isEqualTo(shot.metrics.bounces());
        assertThat(simulation.metrics().hits()).isEqualTo(shot.metrics.hits());
        List<DiscState> kept = simulation.settledDiscs().stream()
                .filter(disc -> !scoringRule.mustBeRemoved(disc, shot.redSide))
                .toList();
        assertThat(kept).extracting(DiscState::id).isEqualTo(shot.keptDiscIds);
        assertThat(scoringRule.score(kept, shot.redSide)).isEqualTo(shot.score);
    }

    private static void assertSameDiscs(List<DiscState> actual, List<DiscState> expected) {
        assertThat(actual).hasSameSizeAs(expected);
        for (int i = 0; i < expected.size(); i++) {
            DiscState disc = actual.get(i);
            DiscState reference = expected.get(i);
            assertThat(disc.id()).isEqualTo(reference.id());
            assertThat(disc.team()).isEqualTo(reference.team());
            assertThat(disc.x()).isCloseTo(reference.x(), within(TOLERANCE_CM));
            assertThat(disc.y()).isCloseTo(reference.y(), within(TOLERANCE_CM));
            assertThat(disc.vx()).isCloseTo(reference.vx(), within(TOLERANCE_CM));
            assertThat(disc.vy()).isCloseTo(reference.vy(), within(TOLERANCE_CM));
            assertThat(disc.theta()).isCloseTo(reference.theta(), within(TOLERANCE_CM));
            assertThat(disc.omega()).isCloseTo(reference.omega(), within(TOLERANCE_CM));
        }
    }

    static Stream<RecordedShot> recordedShots() {
        List<RecordedShot> shots = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                SimulatorParityTest.class.getResourceAsStream("/parity/simulator-0.3.tsv"),
                StandardCharsets.UTF_8))) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                String[] fields = line.split("\t", -1);
                if (fields[0].equals("shot")) {
                    shots.add(new RecordedShot(fields[1], Side.valueOf(fields[2])));
                } else {
                    shots.getLast().add(fields);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return shots.stream();
    }

    private static final class RecordedShot {

        private final String name;
        private final Side redSide;
        private final List<DiscState> initialDiscs = new ArrayList<>();
        private final List<DiscState> checkpointDiscs = new ArrayList<>();
        private final List<DiscState> finalDiscs = new ArrayList<>();
        private LaunchCommand launch;
        private int ticks;
        private ShotMetrics metrics;
        private TeamTally score;
        private List<UUID> keptDiscIds;

        private RecordedShot(String name, Side redSide) {
            this.name = name;
            this.redSide = redSide;
        }

        private void add(String[] fields) {
            switch (fields[0]) {
                case "disc" -> initialDiscs.add(disc(fields));
                case "tick45" -> checkpointDiscs.add(disc(fields));
                case "final" -> finalDiscs.add(disc(fields));
                case "launch" -> launch = new LaunchCommand(id(fields[1]), team(fields[2]), number(fields[3]),
                        number(fields[4]), number(fields[5]), number(fields[6]), number(fields[7]));
                case "result" -> {
                    ticks = Integer.parseInt(fields[1]);
                    metrics = new ShotMetrics(
                            number(fields[2]), Integer.parseInt(fields[3]), Integer.parseInt(fields[4]));
                    score = new TeamTally(Integer.parseInt(fields[5]), Integer.parseInt(fields[6]));
                    keptDiscIds = fields[7].isEmpty()
                            ? List.of()
                            : Stream.of(fields[7].split(",")).map(RecordedShot::id).toList();
                }
                default -> throw new IllegalArgumentException("Unknown fixture line: " + fields[0]);
            }
        }

        private static DiscState disc(String[] fields) {
            return new DiscState(id(fields[1]), team(fields[2]), number(fields[3]), number(fields[4]),
                    number(fields[5]), number(fields[6]), number(fields[7]), number(fields[8]));
        }

        private static UUID id(String value) {
            return new UUID(0, Long.parseLong(value));
        }

        private static Team team(String value) {
            return Team.values()[Integer.parseInt(value)];
        }

        private static double number(String value) {
            return Double.parseDouble(value);
        }

        @Override
        public String toString() {
            return name;
        }
    }
}

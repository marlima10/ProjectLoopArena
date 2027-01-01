package br.com.discstrike.match.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.match.application.MatchView.Simulation;
import br.com.discstrike.match.application.MatchView.SimulationStatus;
import br.com.discstrike.match.application.ShotRepository.SimulatedShot;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.ShotStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Which frame belongs to a snapshot. MatchReadApiIT covers the queries. */
class MatchQueryServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");
    private static final UUID MATCH = new UUID(1, 1);
    private static final UUID PLAYER = new UUID(2, 1);
    private static final UUID SHOT = new UUID(3, 1);

    private final MatchReadRepository reads = mock();
    private final MatchRepository matches = mock();
    private final ShotRepository shots = mock();
    private final ShotRunner runner = mock();
    private final MatchQueryService service =
            new MatchQueryService(reads, matches, shots, runner, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void simulateAShot() {
        Match match = mock();
        MatchState state = mock();
        when(match.id()).thenReturn(MATCH);
        when(match.stateVersion()).thenReturn(5L);
        when(match.state()).thenReturn(state);
        when(state.phase()).thenReturn(MatchPhase.SIMULATING);
        when(reads.isParticipant(MATCH, PLAYER)).thenReturn(true);
        when(matches.findById(MATCH)).thenReturn(Optional.of(match));
        when(runner.isSimulating(MATCH)).thenReturn(true);
        store(ShotStatus.ACCEPTED);
    }

    @Test
    void theFrameOfTheShotInProgressIsTheCurrentTable() {
        ShotFrame frame = show(SHOT, 5);

        assertThat(simulation().latestFrame()).contains(frame);
        assertThat(simulation().status()).isEqualTo(SimulationStatus.RUNNING);
    }

    @Test
    void aFrameOfAnotherShotOrVersionIsIgnored() {
        show(new UUID(3, 2), 5);
        assertThat(simulation().latestFrame()).isEmpty();

        show(SHOT, 4);
        assertThat(simulation().latestFrame()).isEmpty();
    }

    @Test
    void aShotThatIsNotRunningHasNoFrame() {
        show(SHOT, 5);
        store(ShotStatus.FAILED_RECOVERY);
        assertThat(simulation().latestFrame()).isEmpty();

        store(ShotStatus.ACCEPTED);
        when(runner.isSimulating(MATCH)).thenReturn(false);
        assertThat(simulation().status()).isEqualTo(SimulationStatus.RECOVERING);
        assertThat(simulation().latestFrame()).isEmpty();
    }

    private void store(ShotStatus status) {
        when(shots.findSimulated(MATCH, 5)).thenReturn(
                Optional.of(new SimulatedShot(SHOT, status, NOW.minusSeconds(10))));
    }

    private ShotFrame show(UUID shot, long stateVersion) {
        ShotFrame frame = new ShotFrame(MATCH, shot, stateVersion, 3, 27, NOW, List.of());
        when(runner.latestFrame(MATCH)).thenReturn(Optional.of(frame));
        return frame;
    }

    private Simulation simulation() {
        return service.snapshot(MATCH, PLAYER).simulation().orElseThrow();
    }
}

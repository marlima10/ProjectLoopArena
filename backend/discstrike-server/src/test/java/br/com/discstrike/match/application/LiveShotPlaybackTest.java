package br.com.discstrike.match.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.physics.SimulationStatus;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchPlayer;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.stream.LongStream;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;

/** The time passes only when the playback sleeps, so the pace is exact. */
class LiveShotPlaybackTest {

    private static final long FRAME = 50_000_000;
    private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");
    private static final UUID SHOT = new UUID(3, 1);

    private final MatchRules rules = MatchRules.digital03();
    private final Match match = launchedMatch();
    private final FakeTimer timer = new FakeTimer();
    private final List<ShotFrame> frames = new ArrayList<>();
    private final List<Long> shownAt = new ArrayList<>();

    private static final class FakeTimer implements LiveShotPlayback.Timer {

        /** Near the limit, because a monotonic clock may start anywhere. */
        private static final long START = Long.MAX_VALUE - FRAME;
        private long now = START;
        private long oversleep;

        @Override
        public long nanoTime() {
            return now;
        }

        @Override
        public void sleep(long nanos) throws InterruptedException {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            now += nanos + oversleep;
        }

        private long elapsed() {
            return now - START;
        }
    }

    @Test
    void completeFramesComeTwentyTimesPerSecondAndTheResultIsTheSame() {
        ShotSimulation shown = simulation();
        ShotSimulation immediate = simulation();
        immediate.runToEnd();

        playback(this::record).play(SHOT, match, shown);

        assertThat(shown.settledDiscs()).isEqualTo(immediate.settledDiscs());
        assertThat(shown.metrics()).isEqualTo(immediate.metrics());
        assertThat(shown.tick()).isEqualTo(immediate.tick());
        int expected = (shown.tick() - 1) / 9;
        assertThat(frames).hasSize(expected);
        assertThat(frames).extracting(ShotFrame::frameSeq)
                .containsExactlyElementsOf(LongStream.rangeClosed(1, expected).boxed().toList());
        assertThat(shownAt).containsExactlyElementsOf(
                LongStream.rangeClosed(1, expected).map(seq -> seq * FRAME).boxed().toList());
        assertThat(frames).allSatisfy(frame -> {
            assertThat(frame.matchId()).isEqualTo(match.id());
            assertThat(frame.shotId()).isEqualTo(SHOT);
            assertThat(frame.stateVersion()).isEqualTo(1);
            assertThat(frame.tick()).isEqualTo(Math.toIntExact(frame.frameSeq() * 9));
            assertThat(frame.capturedAt()).isEqualTo(NOW);
            assertThat(frame.discs()).hasSize(1);
        });
        assertThat(timer.elapsed()).isEqualTo(shown.tick() * 1_000_000_000L / 180);
    }

    /** After a long pause the simulation catches up with the clock instead of sending a burst. */
    @Test
    void framesWhoseTurnHasPassedAreSkipped() {
        playback(frame -> {
            record(frame);
            if (frame.frameSeq() == 2) {
                timer.now += 5 * FRAME;
            }
        }).play(SHOT, match, simulation());

        assertThat(frames).extracting(ShotFrame::frameSeq).startsWith(1L, 2L, 7L, 8L);
        assertThat(shownAt).startsWith(FRAME, 2 * FRAME, 7 * FRAME, 8 * FRAME);
    }

    @Test
    void aFrameThatCannotBeSentDoesNotStopTheShot() {
        ShotSimulation simulation = simulation();

        playback(_ -> {
            throw new IllegalStateException("no broker");
        }).play(SHOT, match, simulation);

        assertThat(simulation.status()).isEqualTo(SimulationStatus.SETTLED);
    }

    @Test
    void theServerStoppingInterruptsTheShotWithoutAResult() {
        ShotSimulation simulation = simulation();
        LiveShotPlayback playback = playback(_ -> Thread.currentThread().interrupt());

        assertThatExceptionOfType(CancellationException.class)
                .isThrownBy(() -> playback.play(SHOT, match, simulation));

        assertThat(Thread.interrupted()).isTrue();
        assertThat(simulation.status()).isEqualTo(SimulationStatus.RUNNING);
    }

    @Test
    void theLatestFrameLastsUntilItsOwnShotIsFinished() {
        LiveShotPlayback playback = playback(this::record);
        assertThat(playback.latestFrame(match.id())).isEmpty();

        playback.play(SHOT, match, simulation());
        assertThat(playback.latestFrame(match.id())).contains(frames.getLast());

        playback.finished(new UUID(3, 2), match.id());
        assertThat(playback.latestFrame(match.id())).contains(frames.getLast());
        playback.finished(SHOT, match.id());
        assertThat(playback.latestFrame(match.id())).isEmpty();
    }

    /** The delay is the one of the simulation clock, not of the arrival of the frame at the players. */
    @Test
    void aRecordingShowsHowLateEachInstantOfTheSimulationWas() throws IOException {
        int lastTick = simulationTicks();
        timer.oversleep = 3_000_000;

        List<RecordedEvent> paces = recordedPaces(() -> playback(frame -> {
            record(frame);
            if (frame.frameSeq() == 2) {
                timer.now += 5 * FRAME;
            }
        }).play(SHOT, match, simulation()));

        assertThat(paces).hasSize((lastTick + 8) / 9);
        assertThat(paces).extracting(pace -> pace.getInt("tick")).startsWith(9, 18, 27).endsWith(lastTick);
        // After the pause, each instant already passed is late by what is left of it.
        assertThat(paces.subList(0, 8)).extracting(pace -> pace.getDuration("delay").toMillis())
                .containsExactly(3L, 3L, 203L, 153L, 103L, 53L, 3L, 3L);
        assertThat(paces.subList(0, 8)).extracting(pace -> pace.getBoolean("skipped"))
                .containsExactly(false, false, true, true, true, true, false, false);
        assertThat(paces.getLast().getBoolean("skipped")).isFalse();
        assertThat(frames).hasSize(Math.toIntExact(
                paces.stream().filter(pace -> !pace.getBoolean("skipped")).count()) - 1);
    }

    private static List<RecordedEvent> recordedPaces(Runnable play) throws IOException {
        Path file = Files.createTempFile("pace", ".jfr");
        try (Recording recording = new Recording()) {
            recording.enable(SimulationPaceEvent.class);
            recording.start();
            play.run();
            recording.stop();
            recording.dump(file);
            return RecordingFile.readAllEvents(file).stream()
                    .filter(event -> event.getEventType().getName().equals(SimulationPaceEvent.NAME))
                    .toList();
        } finally {
            Files.delete(file);
        }
    }

    private int simulationTicks() {
        ShotSimulation simulation = simulation();
        simulation.runToEnd();
        return simulation.tick();
    }

    private interface FrameListener {

        void shown(ShotFrame frame);
    }

    private LiveShotPlayback playback(FrameListener listener) {
        return new LiveShotPlayback(
                event -> listener.shown((ShotFrame) event), Clock.fixed(NOW, ZoneOffset.UTC), timer);
    }

    private void record(ShotFrame frame) {
        frames.add(frame);
        shownAt.add(timer.elapsed());
    }

    private ShotSimulation simulation() {
        return match.engine(rules).simulate(match.state());
    }

    private Match launchedMatch() {
        PhysicsConfig physics = PhysicsConfig.java1();
        MatchEngine engine = new MatchEngine(physics, rules);
        Match started = Match.start(new UUID(1, 1), new UUID(1, 2), rules.version(), physics,
                List.of(new MatchPlayer(new UUID(2, 1), Team.RED), new MatchPlayer(new UUID(2, 2), Team.BLUE)),
                engine.start(Team.RED), NOW).match();
        LaunchRequest request = new LaunchRequest(UUID.randomUUID(), 0, new BigDecimal("125"), new BigDecimal("635"),
                BigDecimal.ZERO, new BigDecimal("68.118"), BigDecimal.ZERO);
        return started.launch(request, Team.RED, SHOT, new UUID(4, 1), engine, NOW).transition().match();
    }
}

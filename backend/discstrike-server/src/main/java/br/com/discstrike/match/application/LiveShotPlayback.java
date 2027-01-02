package br.com.discstrike.match.application;

import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.physics.SimulationStatus;
import br.com.discstrike.match.domain.Match;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Runs the simulation in real time and announces a {@link ShotFrame} about 20 times per second. The thread sleeps
 * between the frames, holding neither the match nor a transaction.
 *
 * <p>Each frame has a fixed instant, counted from the start, so delays do not accumulate. A frame whose turn has
 * passed is skipped, which also keeps the average rate after a pause.
 */
@Component
class LiveShotPlayback implements ShotPlayback {

    static final int FRAMES_PER_SECOND = 20;

    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);
    private static final Logger LOG = LoggerFactory.getLogger(LiveShotPlayback.class);

    /** Monotonic time, replaced in tests. */
    interface Timer {

        long nanoTime();

        void sleep(long nanos) throws InterruptedException;
    }

    private static final Timer SYSTEM = new Timer() {

        @Override
        public long nanoTime() {
            return System.nanoTime();
        }

        @Override
        public void sleep(long nanos) throws InterruptedException {
            TimeUnit.NANOSECONDS.sleep(nanos);
        }
    };

    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final Timer timer;
    private final Map<UUID, ShotFrame> latest = new ConcurrentHashMap<>();

    @Autowired
    LiveShotPlayback(ApplicationEventPublisher events, Clock clock) {
        this(events, clock, SYSTEM);
    }

    LiveShotPlayback(ApplicationEventPublisher events, Clock clock, Timer timer) {
        this.events = events;
        this.clock = clock;
        this.timer = timer;
    }

    @Override
    public void play(UUID shotId, Match match, ShotSimulation simulation) {
        int ticksPerSecond = match.physics().ticksPerSecond();
        int ticksPerFrame = Math.max(1, ticksPerSecond / FRAMES_PER_SECOND);
        long start = timer.nanoTime();
        for (long frameSeq = 1; simulation.status() == SimulationStatus.RUNNING; frameSeq++) {
            advance(simulation, ticksPerFrame);
            long elapsed = simulation.tick() * SECOND / ticksPerSecond;
            long next = (simulation.tick() + ticksPerFrame) * SECOND / ticksPerSecond;
            sleepUntil(start + elapsed);
            long reached = timer.nanoTime() - start;
            // The last positions are the ones of the result, which follows immediately.
            boolean settled = simulation.status() != SimulationStatus.RUNNING;
            boolean skipped = !settled && reached >= next;
            SimulationPaceEvent.record(simulation.tick(), reached - elapsed, skipped);
            if (!settled && !skipped) {
                show(new ShotFrame(match.id(), shotId, match.stateVersion(), frameSeq, simulation.tick(),
                        clock.instant(), simulation.frame()));
            }
        }
    }

    @Override
    public Optional<ShotFrame> latestFrame(UUID matchId) {
        return Optional.ofNullable(latest.get(matchId));
    }

    @Override
    public void finished(UUID shotId, UUID matchId) {
        // The next shot of the match may have started already.
        latest.computeIfPresent(matchId, (_, frame) -> frame.shotId().equals(shotId) ? null : frame);
    }

    private static void advance(ShotSimulation simulation, int ticks) {
        for (int i = 0; i < ticks && simulation.status() == SimulationStatus.RUNNING; i++) {
            simulation.advance();
        }
    }

    private void sleepUntil(long instant) {
        try {
            for (long left = instant - timer.nanoTime(); left > 0; left = instant - timer.nanoTime()) {
                timer.sleep(left);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new CancellationException("The server is stopping");
        }
    }

    /** A frame that cannot be sent is only a frame less: the shot goes on. */
    private void show(ShotFrame frame) {
        latest.put(frame.matchId(), frame);
        try {
            events.publishEvent(frame);
        } catch (RuntimeException exception) {
            LOG.warn("Frame {} of shot {} was not sent", frame.frameSeq(), frame.shotId(), exception);
        }
    }
}

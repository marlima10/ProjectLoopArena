package br.com.discstrike.engine.physics;

import br.com.discstrike.engine.geometry.TableGeometry;
import br.com.discstrike.engine.model.DiscState;
import java.util.List;
import java.util.UUID;

/**
 * Fixed-step simulation of one shot. The caller decides when to tick, so frames can be paced by a clock
 * outside the engine. Discs are processed in the given order, which makes equal inputs give equal results.
 * Instances are not thread-safe.
 */
public final class ShotSimulation {

    private final PhysicsConfig config;
    private final CollisionSolver solver;
    private final List<DiscBody> bodies;
    private final UUID launchedDiscId;
    private SimulationStatus status = SimulationStatus.RUNNING;
    private int tick;
    private int quietTicks;
    private double distance;
    private int bounces;
    private int hits;

    public ShotSimulation(TableGeometry table, PhysicsConfig config, List<DiscState> discs, UUID launchedDiscId) {
        if (discs.stream().filter(disc -> disc.id().equals(launchedDiscId)).count() != 1) {
            throw new IllegalArgumentException("The launched disc must appear exactly once on the table");
        }
        this.config = config;
        this.solver = new CollisionSolver(table, config);
        this.bodies = discs.stream().map(DiscBody::new).toList();
        this.launchedDiscId = launchedDiscId;
    }

    /** Advances one tick. Does nothing once the simulation has ended. */
    public SimulationStatus advance() {
        if (status != SimulationStatus.RUNNING) {
            return status;
        }
        tick++;
        slideDiscs();
        for (int pass = 0; pass < config.solverPasses(); pass++) {
            resolveWalls();
            resolvePairs();
        }
        quietTicks = bodies.stream().allMatch(body -> body.isQuiet(config)) ? quietTicks + 1 : 0;
        if (quietTicks >= config.settleTicks()) {
            status = SimulationStatus.SETTLED;
        } else if (tick >= config.maxTicks()) {
            status = SimulationStatus.UNSTABLE;
        }
        return status;
    }

    public SimulationStatus runToEnd() {
        while (status == SimulationStatus.RUNNING) {
            advance();
        }
        return status;
    }

    public SimulationStatus status() {
        return status;
    }

    public int tick() {
        return tick;
    }

    public UUID launchedDiscId() {
        return launchedDiscId;
    }

    /** Current positions for display only; the official result is {@link #settledDiscs()}. */
    public List<DiscState> frame() {
        return bodies.stream().map(DiscBody::toState).toList();
    }

    /**
     * Resting positions, before the rules remove any disc.
     *
     * @throws IllegalStateException if the discs did not settle
     */
    public List<DiscState> settledDiscs() {
        requireSettled();
        return bodies.stream().map(body -> body.toState().stopped()).toList();
    }

    /** @throws IllegalStateException if the discs did not settle */
    public ShotMetrics metrics() {
        requireSettled();
        return new ShotMetrics(distance, bounces, hits);
    }

    private void slideDiscs() {
        for (DiscBody body : bodies) {
            double moved = body.slide(config, config.tickSeconds());
            if (isLaunched(body)) {
                distance += moved;
            }
        }
    }

    private void resolveWalls() {
        for (DiscBody body : bodies) {
            int wallBounces = solver.resolveWalls(body);
            if (isLaunched(body)) {
                bounces += wallBounces;
            }
        }
    }

    private void resolvePairs() {
        for (int i = 0; i < bodies.size(); i++) {
            for (int j = i + 1; j < bodies.size(); j++) {
                DiscBody a = bodies.get(i);
                DiscBody b = bodies.get(j);
                if (solver.resolvePair(a, b) && (isLaunched(a) || isLaunched(b))) {
                    hits++;
                }
            }
        }
    }

    private boolean isLaunched(DiscBody body) {
        return body.id.equals(launchedDiscId);
    }

    private void requireSettled() {
        if (status != SimulationStatus.SETTLED) {
            throw new IllegalStateException("No official result while the simulation is " + status);
        }
    }
}

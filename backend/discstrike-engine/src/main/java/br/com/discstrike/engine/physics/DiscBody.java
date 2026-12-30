package br.com.discstrike.engine.physics;

import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Team;
import java.util.UUID;

/** Mutable working copy of a disc, confined to one simulation. */
final class DiscBody {

    private static final double FULL_TURN = 2 * Math.PI;

    final UUID id;
    private final Team team;
    double x;
    double y;
    double vx;
    double vy;
    double omega;
    private double theta;

    DiscBody(DiscState state) {
        id = state.id();
        team = state.team();
        x = state.x();
        y = state.y();
        vx = state.vx();
        vy = state.vy();
        theta = state.theta();
        omega = state.omega();
    }

    DiscState toState() {
        return new DiscState(id, team, x, y, vx, vy, theta, omega);
    }

    /** Applies sliding friction, then moves with the reduced velocities. Returns the distance moved. */
    double slide(PhysicsConfig config, double dt) {
        double speed = speed();
        if (speed > 0) {
            double factor = Math.max(0, speed - config.linearDeceleration() * dt) / speed;
            vx *= factor;
            vy *= factor;
        }
        omega = Math.signum(omega) * Math.max(0, Math.abs(omega) - config.angularDeceleration() * dt);
        theta = (theta + omega * dt) % FULL_TURN;
        double dx = vx * dt;
        double dy = vy * dt;
        x += dx;
        y += dy;
        return Math.sqrt(dx * dx + dy * dy);
    }

    boolean isQuiet(PhysicsConfig config) {
        return speed() < config.restSpeed() && Math.abs(omega) < config.restSpin();
    }

    private double speed() {
        return Math.sqrt(vx * vx + vy * vy);
    }
}

package br.com.discstrike.engine.model;

import java.util.Objects;
import java.util.UUID;

/** Disc position (cm), velocity (cm/s), orientation (rad) and spin (rad/s). */
public record DiscState(
        UUID id, Team team, double x, double y, double vx, double vy, double theta, double omega) {

    public DiscState {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(team, "team");
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(vx) || !Double.isFinite(vy)
                || !Double.isFinite(theta) || !Double.isFinite(omega)) {
            throw new IllegalArgumentException("Disc state must be finite");
        }
    }

    public static DiscState atRest(UUID id, Team team, double x, double y) {
        return new DiscState(id, team, x, y, 0, 0, 0, 0);
    }

    public DiscState stopped() {
        return new DiscState(id, team, x, y, 0, 0, theta, 0);
    }
}

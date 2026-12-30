package br.com.discstrike.engine.physics;

import br.com.discstrike.engine.geometry.TableGeometry;

/**
 * Impulse equations for equal discs of normalized mass 1, approximated as solid disks.
 * Tangential impulses are limited by contact friction.
 */
final class CollisionSolver {

    /** Extra separation (cm) that keeps corrected discs from touching again through rounding. */
    private static final double SEPARATION_SLOP = 0.0001;

    private final TableGeometry table;
    private final PhysicsConfig config;
    private final double radius;
    private final double inertia;

    CollisionSolver(TableGeometry table, PhysicsConfig config) {
        this.table = table;
        this.config = config;
        this.radius = table.discRadius();
        this.inertia = 0.5 * radius * radius;
    }

    /** Pushes the disc back inside the table and returns how many walls it bounced off. */
    int resolveWalls(DiscBody disc) {
        int bounces = 0;
        if (disc.x < radius) {
            disc.x = radius;
            bounces += bounce(disc, 1, 0);
        }
        if (disc.x > table.width() - radius) {
            disc.x = table.width() - radius;
            bounces += bounce(disc, -1, 0);
        }
        if (disc.y < radius) {
            disc.y = radius;
            bounces += bounce(disc, 0, 1);
        }
        if (disc.y > table.height() - radius) {
            disc.y = table.height() - radius;
            bounces += bounce(disc, 0, -1);
        }
        return bounces;
    }

    /** Separates overlapping discs and returns whether an impulse was exchanged. */
    boolean resolvePair(DiscBody a, DiscBody b) {
        double dx = b.x - a.x;
        double dy = b.y - a.y;
        double distance = Math.sqrt(dx * dx + dy * dy);
        if (distance >= 2 * radius) {
            return false;
        }
        // Coincident centres have no direction: a fixed normal keeps the result deterministic.
        double nx = distance > 0 ? dx / distance : 1;
        double ny = distance > 0 ? dy / distance : 0;
        double correction = (2 * radius - distance) / 2 + SEPARATION_SLOP;
        a.x -= nx * correction;
        a.y -= ny * correction;
        b.x += nx * correction;
        b.y += ny * correction;
        return exchangeImpulse(a, b, nx, ny);
    }

    private int bounce(DiscBody disc, double nx, double ny) {
        double normalSpeed = disc.vx * nx + disc.vy * ny;
        if (normalSpeed >= 0) {
            return 0;
        }
        double tx = -ny;
        double ty = nx;
        double normalImpulse = -(1 + config.wallRestitution()) * normalSpeed;
        double slip = disc.vx * tx + disc.vy * ty - radius * disc.omega;
        double tangentImpulse = limitByFriction(-slip / (1 + radius * radius / inertia), normalImpulse);
        disc.vx += normalImpulse * nx + tangentImpulse * tx;
        disc.vy += normalImpulse * ny + tangentImpulse * ty;
        disc.omega -= radius * tangentImpulse / inertia;
        return 1;
    }

    private boolean exchangeImpulse(DiscBody a, DiscBody b, double nx, double ny) {
        double approach = (b.vx - a.vx) * nx + (b.vy - a.vy) * ny;
        if (approach >= 0) {
            return false;
        }
        double tx = -ny;
        double ty = nx;
        double normalImpulse = -(1 + config.discRestitution()) * approach / 2;
        double slip = (b.vx - a.vx) * tx + (b.vy - a.vy) * ty - radius * (a.omega + b.omega);
        double tangentImpulse = limitByFriction(-slip / (2 + 2 * radius * radius / inertia), normalImpulse);
        double impulseX = normalImpulse * nx + tangentImpulse * tx;
        double impulseY = normalImpulse * ny + tangentImpulse * ty;
        a.vx -= impulseX;
        a.vy -= impulseY;
        b.vx += impulseX;
        b.vy += impulseY;
        a.omega -= radius * tangentImpulse / inertia;
        b.omega -= radius * tangentImpulse / inertia;
        return true;
    }

    private double limitByFriction(double impulse, double normalImpulse) {
        double limit = config.contactFriction() * normalImpulse;
        return Math.clamp(impulse, -limit, limit);
    }
}

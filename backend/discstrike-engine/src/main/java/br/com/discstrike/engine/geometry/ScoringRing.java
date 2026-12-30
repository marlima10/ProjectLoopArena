package br.com.discstrike.engine.geometry;

/** Target region worth {@code points} up to {@code radius} (cm, inclusive) from the target centre. */
public record ScoringRing(double radius, int points) {

    public ScoringRing {
        if (!(radius > 0) || !Double.isFinite(radius) || points <= 0) {
            throw new IllegalArgumentException("Scoring ring needs a positive radius and positive points");
        }
    }
}

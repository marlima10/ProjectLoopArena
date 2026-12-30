package br.com.discstrike.engine.rules;

import br.com.discstrike.engine.geometry.TableGeometry;
import java.util.Objects;

/** Versioned rules, frozen for a whole match. The version covers the table, the launch limits and the format. */
public record MatchRules(
        String version, TableGeometry table, LaunchLimits launchLimits, int regularShotsPerTeam, int roundsToWin) {

    public MatchRules {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(launchLimits, "launchLimits");
        if (regularShotsPerTeam < 1 || roundsToWin < 1) {
            throw new IllegalArgumentException("Match rules must be positive");
        }
    }

    /** Simulator 0.3 rules: DS-M01 table, eight discs per team, best of five rounds. */
    public static MatchRules digital03() {
        return new MatchRules("digital-0.3", TableGeometry.dsM01(), new LaunchLimits(88, 3, 100, 360, 0.5), 8, 3);
    }
}

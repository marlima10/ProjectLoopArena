package br.com.discstrike.engine.model;

import java.util.Optional;

/** Non-negative count kept for each team, such as points, attempts or round wins. */
public record TeamTally(int red, int blue) {

    public static final TeamTally ZERO = new TeamTally(0, 0);

    public TeamTally {
        if (red < 0 || blue < 0) {
            throw new IllegalArgumentException("Tally cannot be negative");
        }
    }

    public int of(Team team) {
        return team == Team.RED ? red : blue;
    }

    public TeamTally plus(Team team, int amount) {
        return team == Team.RED ? new TeamTally(red + amount, blue) : new TeamTally(red, blue + amount);
    }

    /** Team with the higher count, or empty when tied. */
    public Optional<Team> leader() {
        if (red == blue) {
            return Optional.empty();
        }
        return Optional.of(red > blue ? Team.RED : Team.BLUE);
    }
}

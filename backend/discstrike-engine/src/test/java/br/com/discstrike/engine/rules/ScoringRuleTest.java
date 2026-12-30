package br.com.discstrike.engine.rules;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.discstrike.engine.geometry.TableGeometry;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ScoringRuleTest {

    private static final double CENTRE_Y = 63.5;

    private final ScoringRule rule = new ScoringRule(TableGeometry.dsM01());

    @ParameterizedTest(name = "{0} cm from the centre is worth {1}")
    @CsvSource({
        "0, 5", "11.4999, 5", "11.5, 5", "11.5001, 3",
        "23.4999, 3", "23.5, 3", "23.5001, 2",
        "33.4999, 2", "33.5, 2", "33.5001, 1",
        "43.4999, 1", "43.5, 1", "43.5001, 0"})
    @DisplayName("RULE-01: the best ring touched counts, with inclusive limits (±1 µm)")
    void scoresTheBestRingTouched(double distance, int points) {
        assertThat(rule.points(disc(Team.RED, 184 - distance, CENTRE_Y), Side.LEFT)).isEqualTo(points);
        assertThat(rule.points(disc(Team.RED, 184, CENTRE_Y + distance), Side.LEFT)).isEqualTo(points);
        assertThat(rule.points(disc(Team.BLUE, 70 + distance, CENTRE_Y), Side.LEFT)).isEqualTo(points);
    }

    @Test
    @DisplayName("RULE-01: a disc on its own target is worth nothing")
    void ownTargetDoesNotScore() {
        assertThat(rule.points(disc(Team.RED, 70, CENTRE_Y), Side.LEFT)).isZero();
        assertThat(rule.points(disc(Team.BLUE, 184, CENTRE_Y), Side.LEFT)).isZero();
    }

    @Test
    void targetsFollowTheTeamsWhenTheyChangeEnds() {
        assertThat(rule.points(disc(Team.RED, 70, CENTRE_Y), Side.RIGHT)).isEqualTo(5);
        assertThat(rule.points(disc(Team.RED, 184, CENTRE_Y), Side.RIGHT)).isZero();
    }

    @Test
    void addsThePointsOfEachTeam() {
        List<DiscState> discs = List.of(
                disc(Team.RED, 184, CENTRE_Y), disc(Team.RED, 164, CENTRE_Y), disc(Team.BLUE, 40, CENTRE_Y));

        assertThat(rule.score(discs, Side.LEFT)).isEqualTo(new TeamTally(8, 2));
    }

    @ParameterizedTest
    @CsvSource({
        "RED, LEFT, 229, true", "RED, LEFT, 228.9999, false", "RED, LEFT, 25, false",
        "BLUE, LEFT, 25, true", "BLUE, LEFT, 25.0001, false", "BLUE, LEFT, 229, false",
        "RED, RIGHT, 25, true", "BLUE, RIGHT, 229, true"})
    @DisplayName("RULE-02: a disc centred in the opponent's launch zone is removed, limit included")
    void removesDiscsFromTheOpponentZone(Team team, Side redSide, double x, boolean removed) {
        assertThat(rule.mustBeRemoved(disc(team, x, CENTRE_Y), redSide)).isEqualTo(removed);
    }

    private static DiscState disc(Team team, double x, double y) {
        return DiscState.atRest(UUID.randomUUID(), team, x, y);
    }
}

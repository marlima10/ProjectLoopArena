package br.com.discstrike.match.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.engine.model.Team;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** RULE-10 and RULE-11. Red always leaves at second 0, so it is out at second 60. */
class AttendanceTest {

    private static final Instant START = Instant.parse("2026-12-31T12:00:00Z");

    private final Attendance redAway = Attendance.EVERYONE.disconnect(Team.RED, at(0));

    @Test
    void nothingEndsTheMatchWhileEveryoneIsPresent() {
        assertThat(Attendance.EVERYONE.departure(at(9_999))).isEmpty();
        assertThat(Attendance.EVERYONE.returnDeadline(Team.RED)).isEmpty();
        assertThat(Attendance.EVERYONE.reconnect(Team.RED, at(0))).isEqualTo(Attendance.EVERYONE);
    }

    @Test
    void theToleranceEndsAtItsExactInstant() {
        assertThat(redAway.returnDeadline(Team.RED)).contains(at(60));
        assertThat(redAway.departure(at(60).minusNanos(1_000))).isEmpty();
        assertThat(redAway.departure(at(60))).contains(blueWinsByAbsence());
    }

    @Test
    void comingBackInTimeEndsTheToleranceAndLeavingAgainStartsAnother() {
        Attendance back = redAway.reconnect(Team.RED, at(60).minusNanos(1_000));

        assertThat(back).isEqualTo(Attendance.EVERYONE);
        assertThat(back.disconnect(Team.RED, at(70)).returnDeadline(Team.RED)).contains(at(130));
    }

    @Test
    void comingBackAtTheDeadlineIsTooLate() {
        assertThat(redAway.reconnect(Team.RED, at(60))).isEqualTo(redAway);
        assertThat(redAway.reconnect(Team.RED, at(61)).departure(at(200))).contains(blueWinsByAbsence());
    }

    @Test
    void aRepeatedSignalDoesNotRestartTheTolerance() {
        assertThat(redAway.disconnect(Team.RED, at(30))).isEqualTo(redAway);
    }

    @Test
    void withBothAwayTheSecondOneHasItsOwnTolerance() {
        Attendance bothAway = redAway.disconnect(Team.BLUE, at(40));

        assertThat(bothAway.departure(at(60))).isEmpty();
        assertThat(bothAway.departure(at(100).minusNanos(1_000))).isEmpty();
        assertThat(bothAway.departure(at(100))).contains(new Departure.Absence(Optional.empty(), at(100)));
    }

    /** Until blue came back, nobody knew if the match would have a winner. */
    @Test
    void theReturnOfTheSecondOneDecidesTheMatchOnlyWhenItHappens() {
        Attendance bothAway = redAway.disconnect(Team.BLUE, at(40));

        assertThat(bothAway.reconnect(Team.BLUE, at(80)).departureAfter(bothAway, at(80)))
                .contains(new Departure.Absence(Optional.of(Team.BLUE), at(80)));
        assertThat(bothAway.reconnect(Team.BLUE, at(110)).departureAfter(bothAway, at(110)))
                .as("too late: it was decided before").contains(new Departure.Absence(Optional.empty(), at(100)));
        assertThat(redAway.disconnect(Team.BLUE, at(70)).departureAfter(redAway, at(70)))
                .contains(blueWinsByAbsence());
        assertThat(redAway.resign(Team.BLUE, at(50)).departureAfter(redAway, at(50)))
                .contains(new Departure.Resignation(Team.RED, at(50)));
    }

    @Test
    void aReturnAfterAResignationDoesNotDecideTheAbsenceBeforeIt() {
        Attendance resigned = redAway.disconnect(Team.BLUE, at(30)).resign(Team.BLUE, at(70));

        for (Attendance attendance : List.of(resigned, resigned.reconnect(Team.BLUE, at(80)))) {
            assertThat(attendance.departure(at(80))).contains(new Departure.Resignation(Team.RED, at(70)));
            assertThat(attendance.departure(at(95))).contains(new Departure.Resignation(Team.RED, at(70)));
        }
    }

    @Test
    void aReturnBeforeTheResignationDecidesTheAbsenceFirst() {
        Attendance back = redAway.disconnect(Team.BLUE, at(30)).reconnect(Team.BLUE, at(65));

        assertThat(back.resign(Team.BLUE, at(70)).departure(at(80))).contains(blueWinsByAbsence());
    }

    @Test
    void theSecondOneWinsByComingBackInTimeEvenIfTheFirstOneCameBackLate() {
        Attendance bothAway = redAway.disconnect(Team.BLUE, at(40)).reconnect(Team.RED, at(70));

        assertThat(bothAway.departure(at(70))).isEmpty();
        assertThat(bothAway.reconnect(Team.BLUE, at(99)).departure(at(99))).contains(blueWinsByAbsence());
        assertThat(bothAway.reconnect(Team.BLUE, at(100)).departure(at(100)))
                .contains(new Departure.Absence(Optional.empty(), at(100)));
    }

    /** Only possible when the decision waits for a simulation. */
    @Test
    void whoLeavesAfterTheOpponentWasOutIsStillTheWinner() {
        assertThat(redAway.disconnect(Team.BLUE, at(60).plusNanos(1_000)).departure(at(500)))
                .contains(blueWinsByAbsence());
        assertThat(redAway.disconnect(Team.BLUE, at(60)).departure(at(61))).isEmpty();
    }

    @Test
    void twoAbsencesAtTheSameInstantLeaveNoWinner() {
        assertThat(redAway.disconnect(Team.BLUE, at(0)).departure(at(60)))
                .contains(new Departure.Absence(Optional.empty(), at(60)));
    }

    @Test
    void onlyTheFirstResignationCounts() {
        Attendance resigned = Attendance.EVERYONE.resign(Team.RED, at(1));

        assertThat(resigned.resign(Team.BLUE, at(2))).isEqualTo(resigned);
        assertThat(resigned.resign(Team.RED, at(2))).isEqualTo(resigned);
        assertThat(resigned.departure(at(2))).contains(new Departure.Resignation(Team.BLUE, at(1)));
        assertThatThrownBy(() -> new Attendance(Map.of(Team.RED, at(1), Team.BLUE, at(2)), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void betweenAResignationAndAnAbsenceTheFirstOneCounts() {
        assertThat(redAway.resign(Team.BLUE, at(59)).departure(at(60)))
                .contains(new Departure.Resignation(Team.RED, at(59)));
        assertThat(redAway.resign(Team.BLUE, at(60)).departure(at(60))).contains(blueWinsByAbsence());
    }

    private static Departure blueWinsByAbsence() {
        return new Departure.Absence(Optional.of(Team.BLUE), at(60));
    }

    private static Instant at(int second) {
        return START.plusSeconds(second);
    }
}

package br.com.discstrike.match.application;

import br.com.discstrike.match.application.AttendanceRepository.AbsenceSignal;
import br.com.discstrike.match.domain.Attendance;
import java.time.Clock;
import java.util.concurrent.Executor;

/** Takes to the coordinator the matches with a player who did not come back in time. */
public final class MatchAbsences {

    private final DueMatches<AbsenceSignal> due;

    public MatchAbsences(
            AttendanceRepository attendances, AttendanceService service, Clock clock, Executor executor) {
        this.due = new DueMatches<>(
                (after, limit) ->
                        attendances.findAbsences(clock.instant().minus(Attendance.TOLERANCE), after, limit),
                AbsenceSignal::matchId, signal -> service.applyAbsences(signal.matchId()), executor);
    }

    /** Sends one batch of matches to the executor, without waiting. */
    public void dispatchDue() {
        due.dispatch();
    }
}

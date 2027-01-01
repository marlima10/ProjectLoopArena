package br.com.discstrike.match.application;

import br.com.discstrike.match.domain.Attendance;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttendanceRepository {

    /** Match with a player away. It is only a hint to look at the match: nothing here decides the result. */
    record AbsenceSignal(UUID matchId, Instant since) {}

    Attendance find(UUID matchId);

    /** Stores the attendance in the transaction of the coordinator. */
    void save(UUID matchId, Attendance attendance);

    /**
     * One page of the matches waiting for a player who left up to {@code limit}, by the oldest absence and then by
     * match. A match that is over or simulating a shot is not included.
     *
     * @param after last signal of the previous page; empty for the first page
     */
    List<AbsenceSignal> findAbsences(Instant limit, Optional<AbsenceSignal> after, int size);
}

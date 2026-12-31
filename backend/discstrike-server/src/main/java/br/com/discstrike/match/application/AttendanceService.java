package br.com.discstrike.match.application;

import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.domain.Attendance;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Service;

/**
 * Players who give up, leave or come back (ADR 016). During a simulation the fact is only stored: {@link ShotRunner}
 * applies it together with the result of the shot.
 *
 * <p>The transport tells who left and who came back; it must do so only for players it already authorized, and only
 * when the last connection of the player to the match is gone. Every method is safe to repeat, and none does
 * anything after the match is over.
 */
@Service
public class AttendanceService {

    private final MatchCoordinator coordinator;
    private final AttendanceRepository attendances;
    private final MatchRules rules;
    private final Clock clock;

    public AttendanceService(
            MatchCoordinator coordinator, AttendanceRepository attendances, MatchRules rules, Clock clock) {
        this.coordinator = coordinator;
        this.attendances = attendances;
        this.rules = rules;
        this.clock = clock;
    }

    @FunctionalInterface
    private interface Change {

        Attendance apply(Attendance attendance, Team team, Instant now);
    }

    /**
     * @return the match after the resignation; still in progress only while its last shot is simulated
     * @throws MatchNotFoundException also when the player is not in the match, so that its existence is not revealed
     */
    public Match resign(UUID matchId, UUID playerId) {
        return change(matchId, playerId, Attendance::resign);
    }

    /**
     * Starts the tolerance of the player, unless it is already running.
     *
     * @return first instant that is too late to come back; empty if the match is over
     */
    public Optional<Instant> disconnected(UUID matchId, UUID playerId) {
        AtomicReference<Optional<Instant>> deadline = new AtomicReference<>(Optional.empty());
        Match match = change(matchId, playerId, (attendance, team, now) -> {
            Attendance changed = attendance.disconnect(team, now);
            deadline.set(changed.returnDeadline(team));
            return changed;
        });
        return match.isOver() ? Optional.empty() : deadline.get();
    }

    /** Ends the tolerance if it is not over yet. The return may also decide the match, if the opponent is out. */
    public Match reconnected(UUID matchId, UUID playerId) {
        return change(matchId, playerId, Attendance::reconnect);
    }

    /** Ends the match if the absences already decided it. */
    Optional<MatchTransition> applyAbsences(UUID matchId) {
        return coordinator.coordinate(matchId, match -> match.isOver()
                ? Optional.empty()
                : endIfDecided(match, attendances.find(matchId), clock.instant()));
    }

    private Match change(UUID matchId, UUID playerId, Change change) {
        AtomicReference<Match> unchanged = new AtomicReference<>();
        return coordinator.coordinate(matchId, match -> {
            Team team = match.teamOf(playerId).orElseThrow(() -> new MatchNotFoundException(matchId));
            unchanged.set(match);
            if (match.isOver()) {
                return Optional.empty();
            }
            Instant now = clock.instant();
            Attendance before = attendances.find(matchId);
            Attendance after = change.apply(before, team, now);
            if (!after.equals(before)) {
                attendances.save(matchId, after);
            }
            return endIfDecided(match, after, now);
        }).map(MatchTransition::match).orElseGet(unchanged::get);
    }

    private Optional<MatchTransition> endIfDecided(Match match, Attendance attendance, Instant now) {
        return match.state().phase() == MatchPhase.SIMULATING
                ? Optional.empty()
                : attendance.departure(now).map(departure -> match.end(departure, rules, now));
    }
}

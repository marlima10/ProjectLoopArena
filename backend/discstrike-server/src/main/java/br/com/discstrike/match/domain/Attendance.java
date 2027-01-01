package br.com.discstrike.match.domain;

import br.com.discstrike.engine.model.Team;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * Who gave up and who is away in a match (ADR 016). It only says when the match has to end: the clocks of the match
 * never stop, and a shot being simulated is settled first.
 *
 * @param resignedAt has at most one team: after the first resignation there is nothing left to give up
 * @param disconnectedAt teams that are away, with the instant it was detected
 */
public record Attendance(Map<Team, Instant> resignedAt, Map<Team, Instant> disconnectedAt) {

    public static final Duration TOLERANCE = Duration.ofSeconds(60);
    public static final Attendance EVERYONE = new Attendance(Map.of(), Map.of());

    public Attendance {
        resignedAt = Map.copyOf(resignedAt);
        disconnectedAt = Map.copyOf(disconnectedAt);
        if (resignedAt.size() > 1) {
            throw new IllegalArgumentException("Only the first resignation counts");
        }
    }

    public Attendance resign(Team team, Instant now) {
        return resignedAt.isEmpty() ? new Attendance(Map.of(team, now), disconnectedAt) : this;
    }

    /** Repeated signals do not restart the tolerance. */
    public Attendance disconnect(Team team, Instant now) {
        return disconnectedAt.containsKey(team) ? this : withAbsence(team, Optional.of(now));
    }

    /**
     * Coming back too late does not undo the absence, even if the match could not end yet. After a resignation the
     * return decides nothing: the absence is kept, as it shows that the other one was not conclusive at that time.
     */
    public Attendance reconnect(Team team, Instant now) {
        if (!resignedAt.isEmpty()) {
            return this;
        }
        return returnDeadline(team).filter(now::isBefore).isPresent() ? withAbsence(team, Optional.empty()) : this;
    }

    /** First instant that is too late to come back; empty if the team is not away. */
    public Optional<Instant> returnDeadline(Team team) {
        return Optional.ofNullable(disconnectedAt.get(team)).map(since -> since.plus(TOLERANCE));
    }

    /** What ends the match, if anything did until now. The first cause counts. */
    public Optional<Departure> departure(Instant now) {
        Optional<Departure> absence = absence(now);
        Optional<Departure> resignation = resignedAt.entrySet().stream().findFirst()
                .map(resigned -> new Departure.Resignation(resigned.getKey().opponent(), resigned.getValue()));
        boolean absentFirst = absence.isPresent()
                && resignation.filter(resigned -> resigned.at().isBefore(absence.get().at())).isEmpty();
        return absentFirst ? absence : resignation;
    }

    /**
     * What ends the match after a change made now. If nothing did before the change, it was decided now: the opponent
     * who comes back in time wins at that moment, not when the tolerance of who left first ended.
     */
    public Optional<Departure> departureAfter(Attendance before, Instant now) {
        Optional<Departure> departure = departure(now);
        return before.departure(now).isPresent()
                ? departure
                : departure.map(decided -> decided.decidedAt(now));
    }

    private Optional<Departure> absence(Instant now) {
        return disconnectedAt.entrySet().stream()
                .min(Map.Entry.<Team, Instant>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .flatMap(first -> lossOf(first.getKey(), now));
    }

    /** @param absent team that left first */
    private Optional<Departure> lossOf(Team absent, Instant now) {
        Instant lostAt = returnDeadline(absent).orElseThrow();
        if (now.isBefore(lostAt)) {
            return Optional.empty();
        }
        Team opponent = absent.opponent();
        // Who only left after winning by absence is still the winner.
        boolean opponentWasAway = Optional.ofNullable(disconnectedAt.get(opponent))
                .filter(since -> !since.isAfter(lostAt)).isPresent();
        if (!opponentWasAway) {
            return Optional.of(new Departure.Absence(Optional.of(opponent), lostAt));
        }
        return returnDeadline(opponent).filter(deadline -> !now.isBefore(deadline))
                .map(deadline -> new Departure.Absence(Optional.empty(), deadline));
    }

    private Attendance withAbsence(Team team, Optional<Instant> since) {
        Map<Team, Instant> absences = new EnumMap<>(Team.class);
        absences.putAll(disconnectedAt);
        since.ifPresentOrElse(instant -> absences.put(team, instant), () -> absences.remove(team));
        return new Attendance(resignedAt, absences);
    }
}

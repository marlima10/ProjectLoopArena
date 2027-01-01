package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.application.AttendanceRepository;
import br.com.discstrike.match.domain.Attendance;
import br.com.discstrike.match.domain.Match;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;

@Repository
class JpaAttendanceRepository implements AttendanceRepository {

    private final EntityManager entities;

    JpaAttendanceRepository(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public Attendance find(UUID matchId) {
        List<MatchPlayerEntity> players = playersOf(matchId);
        return new Attendance(instants(players, MatchPlayerEntity::resignedAt),
                instants(players, MatchPlayerEntity::disconnectedAt));
    }

    @Override
    public void save(UUID matchId, Attendance attendance) {
        playersOf(matchId).forEach(player -> player.update(attendance));
    }

    @Override
    public List<AbsenceSignal> findAbsences(Instant limit, Optional<AbsenceSignal> after, int size) {
        String nextPage = after.isEmpty() ? "" : """
                having min(p.disconnectedAt) > :afterInstant
                    or min(p.disconnectedAt) = :afterInstant and p.matchId > :afterMatch""";
        TypedQuery<AbsenceSignal> query = entities.createQuery("""
                        select new br.com.discstrike.match.application.AttendanceRepository$AbsenceSignal(
                            p.matchId, min(p.disconnectedAt))
                        from MatchPlayerEntity p join MatchEntity m on m.id = p.matchId
                        where m.status in :phases and p.disconnectedAt <= :limit
                        group by p.matchId %s
                        order by min(p.disconnectedAt), p.matchId""".formatted(nextPage), AbsenceSignal.class)
                .setParameter("phases", Match.TIMED_PHASES)
                .setParameter("limit", limit)
                .setMaxResults(size);
        after.ifPresent(last -> query.setParameter("afterInstant", last.since())
                .setParameter("afterMatch", last.matchId()));
        return query.getResultList();
    }

    private List<MatchPlayerEntity> playersOf(UUID matchId) {
        return entities.createQuery(
                        "select p from MatchPlayerEntity p where p.matchId = :matchId", MatchPlayerEntity.class)
                .setParameter("matchId", matchId)
                .getResultList();
    }

    private static Map<Team, Instant> instants(
            List<MatchPlayerEntity> players, Function<MatchPlayerEntity, Instant> instant) {
        return players.stream()
                .filter(player -> instant.apply(player) != null)
                .collect(Collectors.toMap(MatchPlayerEntity::team, instant));
    }
}

package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.application.MatchReadRepository;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
class JpaMatchReadRepository implements MatchReadRepository {

    private final EntityManager entities;

    JpaMatchReadRepository(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public boolean isParticipant(UUID matchId, UUID playerId) {
        return entities.createQuery("""
                        select count(p) from MatchPlayerEntity p
                        where p.matchId = :matchId and p.playerId = :playerId""", Long.class)
                .setParameter("matchId", matchId)
                .setParameter("playerId", playerId)
                .getSingleResult() > 0;
    }

    private record ShotRow(ShotEntity shot, short roundNumber, long stateVersion) {}

    @Override
    public Optional<ShotDetails> findShot(UUID matchId, UUID shotId) {
        return entities.createQuery("""
                        select s, r.number, m.stateVersion
                        from ShotEntity s join RoundEntity r on r.id = s.roundId join MatchEntity m on m.id = s.matchId
                        where s.id = :shotId and s.matchId = :matchId""", ShotRow.class)
                .setParameter("shotId", shotId)
                .setParameter("matchId", matchId)
                .getResultStream()
                .findFirst()
                .map(row -> row.shot().toDetails(row.roundNumber(), row.stateVersion()));
    }

    @Override
    public EventPage findEvents(UUID matchId, long afterSeq, int limit) {
        long lastEventSeq = entities.createQuery(
                        "select m.eventSeq from MatchEntity m where m.id = :matchId", Long.class)
                .setParameter("matchId", matchId)
                .getSingleResult();
        List<StoredEvent> items = entities.createQuery("""
                        select e from MatchEventEntity e
                        where e.matchId = :matchId and e.eventSeq > :afterSeq
                        order by e.eventSeq""", MatchEventEntity.class)
                .setParameter("matchId", matchId)
                .setParameter("afterSeq", afterSeq)
                .setMaxResults(limit)
                .getResultStream()
                .map(MatchEventEntity::toStored)
                .toList();
        return new EventPage(items, lastEventSeq);
    }

    @Override
    public HistoryPage findHistory(UUID playerId, int page, int size) {
        List<PlayedMatch> items = entities.createQuery("""
                        select new br.com.discstrike.match.application.MatchReadRepository$PlayedMatch(
                            m.id, m.status, me.team, opponent.playerId,
                            (select count(r) from RoundEntity r where r.matchId = m.id and r.winnerTeam = :red),
                            (select count(r) from RoundEntity r where r.matchId = m.id and r.winnerTeam = :blue),
                            m.winnerTeam, m.endReason, m.startedAt, m.endedAt)
                        from MatchPlayerEntity me join MatchEntity m on m.id = me.matchId
                            join MatchPlayerEntity opponent
                                on opponent.matchId = me.matchId and opponent.playerId <> me.playerId
                        where me.playerId = :playerId
                        order by m.startedAt desc, m.id desc""", PlayedMatch.class)
                .setParameter("red", Team.RED)
                .setParameter("blue", Team.BLUE)
                .setParameter("playerId", playerId)
                .setFirstResult(page * size)
                .setMaxResults(size)
                .getResultList();
        long totalItems = entities.createQuery(
                        "select count(p) from MatchPlayerEntity p where p.playerId = :playerId", Long.class)
                .setParameter("playerId", playerId)
                .getSingleResult();
        return new HistoryPage(items, totalItems);
    }
}

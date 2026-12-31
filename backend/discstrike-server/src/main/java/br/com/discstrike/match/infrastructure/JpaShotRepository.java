package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.ShotRepository;
import br.com.discstrike.match.domain.Shot;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
class JpaShotRepository implements ShotRepository {

    private final EntityManager entities;

    JpaShotRepository(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public Optional<AcceptedCommand> findCommand(UUID matchId, UUID playerId, UUID commandId) {
        return entities.createQuery("""
                        select s from ShotEntity s join MatchPlayerEntity p on p.id = s.matchPlayerId
                        where s.matchId = :matchId and p.playerId = :playerId and s.commandId = :commandId""",
                        ShotEntity.class)
                .setParameter("matchId", matchId)
                .setParameter("playerId", playerId)
                .setParameter("commandId", commandId)
                .getResultStream()
                .findFirst()
                .map(ShotEntity::toCommand);
    }

    @Override
    public void accept(Shot shot, String bodyHash) {
        UUID roundId = entities.createQuery(
                        "select r.id from RoundEntity r where r.matchId = :matchId and r.number = :number", UUID.class)
                .setParameter("matchId", shot.matchId())
                .setParameter("number", (short) shot.roundNumber())
                .getSingleResult();
        UUID matchPlayerId = entities.createQuery("""
                        select p.id from MatchPlayerEntity p
                        where p.matchId = :matchId and p.playerId = :playerId""", UUID.class)
                .setParameter("matchId", shot.matchId())
                .setParameter("playerId", shot.playerId())
                .getSingleResult();
        entities.persist(new ShotEntity(shot, roundId, matchPlayerId, bodyHash));
    }
}

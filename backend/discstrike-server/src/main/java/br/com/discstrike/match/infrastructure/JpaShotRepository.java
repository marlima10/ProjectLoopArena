package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.ShotRepository;
import br.com.discstrike.match.domain.Shot;
import br.com.discstrike.match.domain.ShotSettlement;
import br.com.discstrike.match.domain.ShotStatus;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JpaShotRepository implements ShotRepository {

    private final EntityManager entities;
    private final JsonMapper json;

    JpaShotRepository(EntityManager entities, JsonMapper json) {
        this.entities = entities;
        this.json = json;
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

    @Override
    public boolean isAccepted(UUID matchId, UUID shotId, long acceptedStateVersion) {
        return entities.createQuery("""
                        select count(s) from ShotEntity s
                        where s.id = :id and s.matchId = :matchId and s.status = :accepted
                            and s.acceptedStateVersion = :version""", Long.class)
                .setParameter("id", shotId)
                .setParameter("matchId", matchId)
                .setParameter("accepted", ShotStatus.ACCEPTED)
                .setParameter("version", acceptedStateVersion)
                .getSingleResult() == 1;
    }

    @Override
    public void settle(ShotSettlement settlement) {
        String result = settlement.result().map(ShotResultDocument::of).map(json::writeValueAsString).orElse(null);
        entities.getReference(ShotEntity.class, settlement.shotId())
                .settle(settlement.status(), result, settlement.transition().occurredAt());
    }
}

package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.ShotRepository;
import br.com.discstrike.match.domain.ExpiredTurn;
import br.com.discstrike.match.domain.Match;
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
        entities.persist(new ShotEntity(shot, roundId(shot.matchId(), shot.roundNumber()),
                matchPlayerId(shot.matchId(), shot.playerId()), bodyHash));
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

    @Override
    public void expire(ExpiredTurn expired) {
        Match match = expired.transition().match();
        entities.persist(new ShotEntity(expired, roundId(match.id(), expired.roundNumber()),
                matchPlayerId(match.id(), match.playerOf(expired.team()))));
    }

    private UUID roundId(UUID matchId, int number) {
        return entities.createQuery(
                        "select r.id from RoundEntity r where r.matchId = :matchId and r.number = :number", UUID.class)
                .setParameter("matchId", matchId)
                .setParameter("number", (short) number)
                .getSingleResult();
    }

    private UUID matchPlayerId(UUID matchId, UUID playerId) {
        return entities.createQuery("""
                        select p.id from MatchPlayerEntity p
                        where p.matchId = :matchId and p.playerId = :playerId""", UUID.class)
                .setParameter("matchId", matchId)
                .setParameter("playerId", playerId)
                .getSingleResult();
    }
}

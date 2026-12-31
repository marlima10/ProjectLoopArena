package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.match.application.MatchRepository;
import br.com.discstrike.match.application.StaleMatchStateException;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchDeadline;
import br.com.discstrike.match.domain.MatchEvent;
import br.com.discstrike.match.domain.MatchPlayer;
import br.com.discstrike.match.domain.MatchTransition;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JpaMatchRepository implements MatchRepository {

    private final EntityManager entities;
    private final JsonMapper json;

    JpaMatchRepository(EntityManager entities, JsonMapper json) {
        this.entities = entities;
        this.json = json;
    }

    @Override
    public void create(MatchTransition started) {
        Match match = started.match();
        Instant now = match.startedAt();
        entities.persist(new MatchEntity(match, json.writeValueAsString(PhysicsDocument.of(match.physics()))));
        match.players().forEach(player -> entities.persist(new MatchPlayerEntity(match, player)));
        entities.persist(new RoundEntity(match.id(), match.state().round(), now));
        persistCheckpointAndEvents(started);
        entities.flush();
    }

    @Override
    public Optional<Match> findById(UUID id) {
        MatchEntity entity = entities.find(MatchEntity.class, id);
        if (entity == null) {
            return Optional.empty();
        }
        // The guarded update of save() goes around the persistence context, which must not keep the old version.
        entities.detach(entity);
        PhysicsDocument physics = json.readValue(entity.physicsConfig(), PhysicsDocument.class);
        return Optional.of(entity.toDomain(physics.config(), playersOf(id), stateOf(id, entity.stateVersion())));
    }

    @Override
    public List<MatchDeadline> findDue(Instant now, Optional<MatchDeadline> after, int limit) {
        String nextPage = after.isEmpty() ? "" : """
                and (m.deadlineAt > :afterInstant or m.deadlineAt = :afterInstant and m.id > :afterMatch)""";
        TypedQuery<MatchDeadline> query = entities.createQuery("""
                        select new br.com.discstrike.match.domain.MatchDeadline(
                            m.id, m.status, m.stateVersion, m.deadlineAt)
                        from MatchEntity m
                        where m.status in :phases and m.deadlineAt <= :now %s
                        order by m.deadlineAt, m.id""".formatted(nextPage), MatchDeadline.class)
                .setParameter("phases", Match.TIMED_PHASES)
                .setParameter("now", now)
                .setMaxResults(limit);
        after.ifPresent(last -> query.setParameter("afterInstant", last.at())
                .setParameter("afterMatch", last.matchId()));
        return query.getResultList();
    }

    @Override
    public void save(MatchTransition transition) {
        Match match = transition.match();
        long previousVersion = match.stateVersion() - 1;
        int updated = entities.createQuery("""
                        update MatchEntity m
                        set m.status = :phase, m.currentTeam = :turn, m.roundNo = :round, m.stateVersion = :version,
                            m.eventSeq = :eventSeq, m.deadlineAt = :deadline
                        where m.id = :id and m.stateVersion = :previousVersion""")
                .setParameter("phase", match.state().phase())
                .setParameter("turn", match.state().round().turn())
                .setParameter("round", (short) match.state().round().number())
                .setParameter("version", match.stateVersion())
                .setParameter("eventSeq", match.lastEventSeq())
                .setParameter("deadline", match.deadlineAt().orElse(null))
                .setParameter("id", match.id())
                .setParameter("previousVersion", previousVersion)
                .executeUpdate();
        if (updated == 0) {
            throw new StaleMatchStateException(match.id(), previousVersion);
        }
        persistCheckpointAndEvents(transition);
        entities.flush();
    }

    private List<MatchPlayer> playersOf(UUID matchId) {
        return entities.createQuery(
                        "select p from MatchPlayerEntity p where p.matchId = :matchId", MatchPlayerEntity.class)
                .setParameter("matchId", matchId)
                .getResultList().stream()
                .map(MatchPlayerEntity::toDomain)
                .sorted(Comparator.comparing(MatchPlayer::team))
                .toList();
    }

    private MatchState stateOf(UUID matchId, long stateVersion) {
        String checkpoint = entities.createQuery("""
                        select c from MatchCheckpointEntity c
                        where c.matchId = :matchId and c.stateVersion = :stateVersion""", MatchCheckpointEntity.class)
                .setParameter("matchId", matchId)
                .setParameter("stateVersion", stateVersion)
                .getResultList().stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Match " + matchId + " has no checkpoint for version " + stateVersion))
                .state();
        return json.readValue(checkpoint, CheckpointDocument.class).state();
    }

    private void persistCheckpointAndEvents(MatchTransition transition) {
        Match match = transition.match();
        Instant occurredAt = transition.occurredAt();
        entities.persist(new MatchCheckpointEntity(
                match, json.writeValueAsString(CheckpointDocument.of(match.state())), occurredAt));
        long eventSeq = transition.firstEventSeq();
        for (MatchEvent event : transition.events()) {
            entities.persist(new MatchEventEntity(
                    match, eventSeq++, type(event), json.writeValueAsString(payload(event)), occurredAt));
        }
    }

    private static String type(MatchEvent event) {
        return switch (event) {
            case MatchEvent.MatchStarted _ -> "MATCH_STARTED";
            case MatchEvent.RoundStarted _ -> "ROUND_STARTED";
            case MatchEvent.TurnStarted _ -> "TURN_STARTED";
            case MatchEvent.ShotStarted _ -> "SHOT_STARTED";
        };
    }

    private static Object payload(MatchEvent event) {
        return switch (event) {
            case MatchEvent.MatchStarted(Match initial) ->
                    MatchSnapshot.of(initial, Map.of(), initial.startedAt());
            case MatchEvent.RoundStarted round -> round;
            case MatchEvent.TurnStarted turn -> turn;
            case MatchEvent.ShotStarted shot -> shot;
        };
    }
}

package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.application.MatchEventsStored;
import br.com.discstrike.match.application.MatchReadRepository.StoredEvent;
import br.com.discstrike.match.application.MatchRepository;
import br.com.discstrike.match.application.StaleMatchStateException;
import br.com.discstrike.match.application.UnreadableMatchException;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchDeadline;
import br.com.discstrike.match.domain.MatchEvent;
import br.com.discstrike.match.domain.MatchPlayer;
import br.com.discstrike.match.domain.MatchTransition;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JpaMatchRepository implements MatchRepository {

    private final EntityManager entities;
    private final JsonMapper json;
    private final ApplicationEventPublisher events;

    JpaMatchRepository(EntityManager entities, JsonMapper json, ApplicationEventPublisher events) {
        this.entities = entities;
        this.json = json;
        this.events = events;
    }

    @Override
    public void create(MatchTransition started) {
        Match match = started.match();
        Instant now = match.startedAt();
        entities.persist(new MatchEntity(match, json.writeValueAsString(PhysicsDocument.of(match.physics()))));
        match.players().forEach(player -> entities.persist(new MatchPlayerEntity(match, player)));
        entities.persist(new RoundEntity(match.id(), match.state().round(), now));
        persistCheckpointAndEvents(started, Optional.empty());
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
        List<MatchPlayer> players = playersOf(id);
        MatchCheckpointEntity checkpoint = findCheckpoint(id, entity.stateVersion())
                .orElseThrow(() -> new UnreadableMatchException(id, "no checkpoint for its current version"));
        return Optional.of(toDomain(entity, players, checkpoint));
    }

    private Match toDomain(MatchEntity entity, List<MatchPlayer> players, MatchCheckpointEntity checkpoint) {
        try {
            PhysicsDocument physics = json.readValue(entity.physicsConfig(), PhysicsDocument.class);
            CheckpointDocument state = json.readValue(checkpoint.state(), CheckpointDocument.class);
            return entity.toDomain(physics.config(), players, state.state());
        } catch (JacksonException | IllegalArgumentException | NullPointerException exception) {
            throw new UnreadableMatchException(checkpoint.matchId(), exception);
        }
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
                            m.eventSeq = :eventSeq, m.deadlineAt = :deadline, m.winnerTeam = :winner,
                            m.endReason = :endReason, m.endedAt = :endedAt
                        where m.id = :id and m.stateVersion = :previousVersion""")
                .setParameter("phase", match.state().phase())
                .setParameter("turn", match.state().round().turn())
                .setParameter("round", (short) match.state().round().number())
                .setParameter("version", match.stateVersion())
                .setParameter("eventSeq", match.lastEventSeq())
                .setParameter("deadline", match.deadlineAt().orElse(null))
                .setParameter("winner", match.state().winner().orElse(null))
                .setParameter("endReason", match.state().endReason().orElse(null))
                .setParameter("endedAt", match.state().endReason().isPresent() ? transition.occurredAt() : null)
                .setParameter("id", match.id())
                .setParameter("previousVersion", previousVersion)
                .executeUpdate();
        if (updated == 0) {
            throw new StaleMatchStateException(match.id(), previousVersion);
        }
        saveRounds(transition);
        persistCheckpointAndEvents(transition, lastSettledShot(transition));
        entities.flush();
    }

    @Override
    public boolean wasReady(UUID matchId, int roundNumber, Team team) {
        return findRound(matchId, roundNumber).filter(round -> round.isReady(team)).isPresent();
    }

    private void saveRounds(MatchTransition transition) {
        Match match = transition.match();
        boolean started = false;
        boolean decided = false;
        for (MatchEvent event : transition.events()) {
            switch (event) {
                case MatchEvent.RoundReadyChanged(var number, var readyTeams) ->
                        round(match.id(), number).markReady(readyTeams);
                case MatchEvent.RoundStarted _ -> started = true;
                case MatchEvent.RoundFinished _ -> decided = true;
                default -> { /* does not change a round by itself */ }
            }
        }
        if (started) {
            entities.persist(new RoundEntity(match.id(), match.state().round(), transition.occurredAt()));
        } else {
            round(match.id(), match.state().round().number())
                    .update(match.state(), decided, transition.occurredAt());
        }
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

    private RoundEntity round(UUID matchId, int number) {
        return findRound(matchId, number)
                .orElseThrow(() -> new IllegalStateException("Match " + matchId + " has no round " + number));
    }

    private Optional<RoundEntity> findRound(UUID matchId, int number) {
        return entities.createQuery(
                        "select r from RoundEntity r where r.matchId = :matchId and r.number = :number",
                        RoundEntity.class)
                .setParameter("matchId", matchId)
                .setParameter("number", (short) number)
                .getResultStream()
                .findFirst();
    }

    /** The shot settled now or, if there is none, the one of the previous checkpoint. */
    private Optional<UUID> lastSettledShot(MatchTransition transition) {
        return transition.events().stream()
                .filter(MatchEvent.ShotSettled.class::isInstance)
                .map(event -> ((MatchEvent.ShotSettled) event).shotId())
                .findFirst()
                .or(() -> Optional.ofNullable(checkpointOf(
                        transition.match().id(), transition.match().stateVersion() - 1).lastSettledShotId()));
    }

    private MatchCheckpointEntity checkpointOf(UUID matchId, long stateVersion) {
        return findCheckpoint(matchId, stateVersion).orElseThrow(() -> new IllegalStateException(
                "Match " + matchId + " has no checkpoint for version " + stateVersion));
    }

    private Optional<MatchCheckpointEntity> findCheckpoint(UUID matchId, long stateVersion) {
        return entities.createQuery("""
                        select c from MatchCheckpointEntity c
                        where c.matchId = :matchId and c.stateVersion = :stateVersion""", MatchCheckpointEntity.class)
                .setParameter("matchId", matchId)
                .setParameter("stateVersion", stateVersion)
                .getResultList().stream()
                .findFirst();
    }

    private void persistCheckpointAndEvents(MatchTransition transition, Optional<UUID> lastSettledShot) {
        Match match = transition.match();
        Instant occurredAt = transition.occurredAt();
        entities.persist(new MatchCheckpointEntity(
                match, lastSettledShot.orElse(null), json.writeValueAsString(CheckpointDocument.of(match.state())),
                occurredAt));
        long eventSeq = transition.firstEventSeq();
        List<StoredEvent> stored = new ArrayList<>();
        for (MatchEvent event : transition.events()) {
            MatchEventDocument document = MatchEventDocument.of(event);
            MatchEventEntity entity = new MatchEventEntity(
                    match, eventSeq++, document.type(), json.writeValueAsString(document.payload()), occurredAt);
            entities.persist(entity);
            stored.add(entity.toStored());
        }
        events.publishEvent(new MatchEventsStored(match.id(), match.roomId(), stored));
    }
}

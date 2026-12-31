package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.MatchRepository;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchEvent;
import br.com.discstrike.match.domain.MatchTransition;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Map;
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
        entities.persist(new MatchCheckpointEntity(
                match, json.writeValueAsString(CheckpointDocument.of(match.state())), now));
        long eventSeq = started.firstEventSeq();
        for (MatchEvent event : started.events()) {
            entities.persist(new MatchEventEntity(
                    match, eventSeq++, type(event), json.writeValueAsString(payload(event)), now));
        }
        entities.flush();
    }

    private static String type(MatchEvent event) {
        return switch (event) {
            case MatchEvent.MatchStarted _ -> "MATCH_STARTED";
            case MatchEvent.RoundStarted _ -> "ROUND_STARTED";
            case MatchEvent.TurnStarted _ -> "TURN_STARTED";
        };
    }

    private static Object payload(MatchEvent event) {
        return switch (event) {
            case MatchEvent.MatchStarted(Match initial) ->
                    MatchSnapshot.of(initial, Map.of(), initial.startedAt());
            case MatchEvent.RoundStarted round -> round;
            case MatchEvent.TurnStarted turn -> turn;
        };
    }
}

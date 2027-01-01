package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.MatchEventsStored;
import br.com.discstrike.match.application.MatchReadRepository.StoredEvent;
import br.com.discstrike.match.application.MatchView.SimulationStatus;
import br.com.discstrike.match.application.PresenceChanged;
import br.com.discstrike.match.application.ShotFrame;
import br.com.discstrike.match.application.ShotInterrupted;
import br.com.discstrike.shared.TopicPublisher;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tells the players what happened in their match, in the formats of docs/WEBSOCKET.md. What is stored is told only
 * after the commit, while the turn of the match is still held: the order is the one of the changes. A failure here
 * does not undo the change; the REST API has it.
 */
@Component
class MatchTopics {

    private static final int SCHEMA_VERSION = 1;

    private final TopicPublisher topics;
    private final JsonMapper json;

    MatchTopics(TopicPublisher topics, JsonMapper json) {
        this.topics = topics;
        this.json = json;
    }

    /** Without the sequence and the version of the durable events, because it is not one of them. */
    record Notice(int schemaVersion, String type, UUID matchId, Instant serverTime, Object payload) {}

    record Disconnected(UUID playerId, Instant graceDeadlineAt) {}

    record Reconnected(UUID playerId) {}

    record Recovering(UUID shotId, SimulationStatus status) {}

    record Frame(
            int schemaVersion, String type, UUID matchId, UUID shotId, long stateVersion, long frameSeq, int tick,
            Instant serverTime, List<MatchSnapshot.Disc> discs) {}

    @TransactionalEventListener
    void eventsStored(MatchEventsStored stored) {
        for (StoredEvent event : stored.events()) {
            MatchEventEnvelope envelope = MatchEventEnvelope.of(stored.matchId(), event, json);
            if (event.type().equals(MatchEventDocument.MATCH_STARTED)) {
                // The guest is still in the room, and learns the ID of the match from this copy.
                topics.publish("/topic/rooms/" + stored.roomId() + "/events", envelope);
            }
            topics.publish(eventsOf(stored.matchId()), envelope);
        }
    }

    @TransactionalEventListener
    void presenceChanged(PresenceChanged change) {
        Notice notice = change.returnDeadline()
                .map(deadline -> notice("PLAYER_DISCONNECTED", change, new Disconnected(change.playerId(), deadline)))
                .orElseGet(() -> notice("PLAYER_RECONNECTED", change, new Reconnected(change.playerId())));
        topics.publish(eventsOf(change.matchId()), notice);
    }

    /** Nothing is stored when the shot will be tried again, so there may be no transaction. */
    @TransactionalEventListener(fallbackExecution = true)
    void shotInterrupted(ShotInterrupted shot) {
        topics.publish(eventsOf(shot.matchId()), new Notice(SCHEMA_VERSION, "MATCH_RECOVERING", shot.matchId(),
                shot.occurredAt(), new Recovering(shot.shotId(), shot.status())));
    }

    @EventListener
    void frame(ShotFrame frame) {
        topics.publishPerishable("/topic/matches/" + frame.matchId() + "/frames",
                new Frame(SCHEMA_VERSION, "GAME_STATE_UPDATED", frame.matchId(), frame.shotId(), frame.stateVersion(),
                        frame.frameSeq(), frame.tick(), frame.capturedAt(), MatchSnapshot.Disc.listOf(frame.discs())));
    }

    private static Notice notice(String type, PresenceChanged change, Object payload) {
        return new Notice(SCHEMA_VERSION, type, change.matchId(), change.occurredAt(), payload);
    }

    private static String eventsOf(UUID matchId) {
        return "/topic/matches/" + matchId + "/events";
    }
}

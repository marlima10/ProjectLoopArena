package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.MatchReadRepository.StoredEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Durable event as in docs/WEBSOCKET.md.
 *
 * @param serverTime when the event happened
 * @param payload fields of this type of event, as stored
 */
record MatchEventEnvelope(
        int schemaVersion, String type, UUID eventId, UUID matchId, long eventSeq, long stateVersion,
        Instant serverTime, Map<String, Object> payload) {

    private static final TypeReference<Map<String, Object>> PAYLOAD = new TypeReference<>() {};

    static MatchEventEnvelope of(UUID matchId, StoredEvent event, JsonMapper json) {
        return new MatchEventEnvelope(event.schemaVersion(), event.type(), event.id(), matchId, event.eventSeq(),
                event.stateVersion(), event.occurredAt(), json.readValue(event.payloadJson(), PAYLOAD));
    }
}

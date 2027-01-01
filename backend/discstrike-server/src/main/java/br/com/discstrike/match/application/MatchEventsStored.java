package br.com.discstrike.match.application;

import br.com.discstrike.match.application.MatchReadRepository.StoredEvent;
import java.util.List;
import java.util.UUID;

/**
 * Durable events written by one transaction. The players may know them only after its commit.
 *
 * @param events in order, as they will be read later
 */
public record MatchEventsStored(UUID matchId, UUID roomId, List<StoredEvent> events) {

    public MatchEventsStored {
        events = List.copyOf(events);
    }
}

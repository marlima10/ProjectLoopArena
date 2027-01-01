package br.com.discstrike.lobby.infrastructure;

import br.com.discstrike.lobby.application.RoomChanged;
import br.com.discstrike.lobby.domain.Room;
import br.com.discstrike.lobby.domain.RoomMember;
import br.com.discstrike.lobby.domain.RoomStatus;
import br.com.discstrike.shared.TopicPublisher;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Tells the members of a room how it is now, in the format of docs/WEBSOCKET.md. Two changes almost simultaneous may
 * be told out of order, so each message has the whole state and the version that orders it.
 */
@Component
class RoomTopics {

    private static final int SCHEMA_VERSION = 1;

    private final TopicPublisher topics;

    RoomTopics(TopicPublisher topics) {
        this.topics = topics;
    }

    record Envelope(
            int schemaVersion, RoomChanged.Type type, UUID roomId, long roomVersion, Instant serverTime,
            Payload payload) {}

    /** @param member null when the change was not made by one of them */
    record Payload(Member member, RoomStatus status, UUID ownerPlayerId, List<Member> members) {}

    /** Without the name, which the player can change. */
    record Member(UUID playerId, int seat, boolean ready) {

        private static Member of(RoomMember member) {
            return new Member(member.playerId(), member.seat(), member.ready());
        }
    }

    @TransactionalEventListener
    void roomChanged(RoomChanged change) {
        Room room = change.room();
        Payload payload = new Payload(change.member().map(Member::of).orElse(null), room.status(), room.ownerId(),
                room.members().stream().map(Member::of).toList());
        topics.publish("/topic/rooms/" + room.id() + "/events", new Envelope(
                SCHEMA_VERSION, change.type(), room.id(), room.version(), change.occurredAt(), payload));
    }
}

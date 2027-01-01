package br.com.discstrike.lobby.application;

import br.com.discstrike.lobby.domain.Room;
import br.com.discstrike.lobby.domain.RoomMember;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Change of a room that interests its members, who may know it only after the commit. It is not stored.
 *
 * @param room after the change
 * @param member who caused it, as it was before leaving; empty when the end of a match changed both players
 */
public record RoomChanged(Type type, Room room, Optional<RoomMember> member, Instant occurredAt) {

    public enum Type { PLAYER_JOINED, PLAYER_LEFT, READY_CHANGED }

    public RoomChanged {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(room, "room");
        Objects.requireNonNull(member, "member");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}

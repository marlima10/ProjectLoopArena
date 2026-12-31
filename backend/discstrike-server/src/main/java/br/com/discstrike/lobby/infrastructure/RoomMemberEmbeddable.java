package br.com.discstrike.lobby.infrastructure;

import br.com.discstrike.lobby.domain.RoomMember;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.Instant;
import java.util.UUID;

/** Row of room_member, except the room and the seat, which are its key in {@link RoomEntity}. */
@Embeddable
record RoomMemberEmbeddable(
        @Column(name = "player_id", nullable = false) UUID playerId,
        @Column(nullable = false) boolean ready,
        @Column(name = "joined_at", nullable = false) Instant joinedAt) {

    static RoomMemberEmbeddable of(RoomMember member) {
        return new RoomMemberEmbeddable(member.playerId(), member.ready(), member.joinedAt());
    }
}

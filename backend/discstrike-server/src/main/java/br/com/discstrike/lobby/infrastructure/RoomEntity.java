package br.com.discstrike.lobby.infrastructure;

import br.com.discstrike.lobby.domain.Invite;
import br.com.discstrike.lobby.domain.Room;
import br.com.discstrike.lobby.domain.RoomMember;
import br.com.discstrike.lobby.domain.RoomMode;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomStatus;
import br.com.discstrike.lobby.domain.RoomVisibility;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

@Entity
@Table(name = "room")
class RoomEntity {

    @Id
    private UUID id;
    @Column(name = "owner_player_id", nullable = false)
    private UUID ownerPlayerId;
    @Column(nullable = false, length = RoomName.MAX_LENGTH)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RoomVisibility visibility;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RoomMode mode;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RoomStatus status;
    @Column(name = "invite_code_hash")
    private byte[] inviteCodeHash;
    @Column(name = "invite_expires_at")
    private Instant inviteExpiresAt;
    @Version
    private Long version;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @ElementCollection
    @CollectionTable(name = "room_member", joinColumns = @JoinColumn(name = "room_id"))
    @MapKeyColumn(name = "seat")
    private Map<Short, RoomMemberEmbeddable> members = new TreeMap<>();

    protected RoomEntity() {
        // Required by JPA.
    }

    RoomEntity(Room room) {
        id = room.id();
        name = room.name().value();
        visibility = room.visibility();
        mode = RoomMode.SINGLE;
        createdAt = room.createdAt();
        update(room);
    }

    /** Copies what can change; seats are updated in place. */
    final void update(Room room) {
        ownerPlayerId = room.ownerId();
        status = room.status();
        inviteCodeHash = room.invite().map(invite -> HexFormat.of().parseHex(invite.codeHash())).orElse(null);
        inviteExpiresAt = room.invite().map(Invite::expiresAt).orElse(null);
        Map<Short, RoomMemberEmbeddable> current = room.members().stream()
                .collect(Collectors.toMap(member -> (short) member.seat(), RoomMemberEmbeddable::of));
        members.keySet().retainAll(current.keySet());
        members.putAll(current);
    }

    Room toDomain() {
        Optional<Invite> invite = Optional.ofNullable(inviteCodeHash)
                .map(hash -> new Invite(HexFormat.of().formatHex(hash), inviteExpiresAt));
        List<RoomMember> seated = members.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new RoomMember(entry.getValue().playerId(), entry.getKey(), entry.getValue().ready(),
                        entry.getValue().joinedAt()))
                .toList();
        return new Room(id, new RoomName(name), visibility, status, ownerPlayerId, seated, invite, createdAt, version);
    }
}

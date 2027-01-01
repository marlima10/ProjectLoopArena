package br.com.discstrike.lobby.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;

/**
 * Immutable room with its members. Every action checks who is asking.
 *
 * @param members in seat order; empty only when the room is closed
 * @param version changes on every saved update
 */
public record Room(
        UUID id,
        RoomName name,
        RoomVisibility visibility,
        RoomStatus status,
        UUID ownerId,
        List<RoomMember> members,
        Optional<Invite> invite,
        Instant createdAt,
        long version) {

    public static final int CAPACITY = 2;

    public Room {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(invite, "invite");
        Objects.requireNonNull(createdAt, "createdAt");
        members = List.copyOf(members);
        if (members.size() > CAPACITY) {
            throw new IllegalArgumentException("Too many members");
        }
    }

    /** The creator owns the room and takes the first seat. */
    public static Room open(UUID id, RoomName name, RoomVisibility visibility, UUID ownerId, Instant now) {
        return new Room(id, name, visibility, RoomStatus.OPEN, ownerId,
                List.of(new RoomMember(ownerId, 1, false, now)), Optional.empty(), now, 0);
    }

    public boolean hasMember(UUID playerId) {
        return members.stream().anyMatch(member -> member.playerId().equals(playerId));
    }

    /** Private rooms look nonexistent to outsiders. */
    public void requireVisibleTo(UUID playerId) {
        if (status == RoomStatus.CLOSED || (visibility == RoomVisibility.PRIVATE && !hasMember(playerId))) {
            throw new RoomRefusedException(RoomRefusal.NOT_FOUND);
        }
    }

    /**
     * Joining again changes nothing.
     *
     * @param inviteHash hash of the code presented by the player; ignored in public rooms
     */
    public Room join(UUID playerId, Optional<String> inviteHash, Instant now) {
        if (status != RoomStatus.CLOSED && hasMember(playerId)) {
            return this;
        }
        boolean invited = inviteHash.isPresent() && invite.isPresent() && invite.get().accepts(inviteHash.get(), now);
        if (!invited) {
            requireVisibleTo(playerId);
        }
        if (members.size() == CAPACITY) {
            throw new RoomRefusedException(RoomRefusal.FULL);
        }
        requireOpen();
        int freeSeat = IntStream.rangeClosed(1, CAPACITY)
                .filter(seat -> members.stream().noneMatch(member -> member.seat() == seat))
                .findFirst().orElseThrow();
        List<RoomMember> joined = new ArrayList<>(members);
        joined.add(freeSeat - 1, new RoomMember(playerId, freeSeat, false, now));
        return with(status, ownerId, joined, invite);
    }

    /**
     * The remaining player becomes the owner, not ready and with no valid invite, because the former owner knows the
     * code. Without players the room closes.
     */
    public Room leave(UUID playerId) {
        requireMember(playerId);
        requireOpen();
        List<RoomMember> remaining = members.stream()
                .filter(member -> !member.playerId().equals(playerId))
                .map(member -> member.withReady(false))
                .toList();
        if (remaining.isEmpty()) {
            return with(RoomStatus.CLOSED, ownerId, remaining, Optional.empty());
        }
        boolean ownerLeft = ownerId.equals(playerId);
        return with(status, ownerLeft ? remaining.getFirst().playerId() : ownerId, remaining,
                ownerLeft ? Optional.empty() : invite);
    }

    public Room withReady(UUID playerId, boolean ready) {
        requireMember(playerId);
        requireOpen();
        return with(status, ownerId, mapMember(playerId, member -> member.withReady(ready)), invite);
    }

    /** The owner starts the match when both seats are taken by ready players. */
    public Room startMatch(UUID playerId) {
        requireOwner(playerId);
        requireOpen();
        if (members.size() < CAPACITY || !members.stream().allMatch(RoomMember::ready)) {
            throw new RoomRefusedException(RoomRefusal.PLAYERS_NOT_READY);
        }
        return with(RoomStatus.IN_MATCH, ownerId, members, invite);
    }

    /** Back to the lobby with the same players, owner and invite; both have to be ready again for another match. */
    public Room finishMatch() {
        if (status != RoomStatus.IN_MATCH) {
            throw new IllegalStateException("Room " + id + " has no match to finish");
        }
        return with(RoomStatus.OPEN, ownerId, members.stream().map(member -> member.withReady(false)).toList(),
                invite);
    }

    /** Replaces the previous invite, which stops working. */
    public Room withInvite(UUID playerId, Invite newInvite) {
        requireOwner(playerId);
        if (visibility != RoomVisibility.PRIVATE) {
            throw new RoomRefusedException(RoomRefusal.NOT_PRIVATE);
        }
        requireOpen();
        return with(status, ownerId, members, Optional.of(newInvite));
    }

    private void requireMember(UUID playerId) {
        requireVisibleTo(playerId);
        if (!hasMember(playerId)) {
            throw new RoomRefusedException(RoomRefusal.NOT_A_MEMBER);
        }
    }

    private void requireOwner(UUID playerId) {
        requireMember(playerId);
        if (!ownerId.equals(playerId)) {
            throw new RoomRefusedException(RoomRefusal.NOT_THE_OWNER);
        }
    }

    private void requireOpen() {
        if (status != RoomStatus.OPEN) {
            throw new RoomRefusedException(RoomRefusal.IN_MATCH);
        }
    }

    private List<RoomMember> mapMember(UUID playerId, Function<RoomMember, RoomMember> change) {
        return members.stream()
                .map(member -> member.playerId().equals(playerId) ? change.apply(member) : member)
                .toList();
    }

    private Room with(RoomStatus newStatus, UUID newOwnerId, List<RoomMember> newMembers, Optional<Invite> newInvite) {
        return new Room(id, name, visibility, newStatus, newOwnerId, newMembers, newInvite, createdAt, version);
    }
}

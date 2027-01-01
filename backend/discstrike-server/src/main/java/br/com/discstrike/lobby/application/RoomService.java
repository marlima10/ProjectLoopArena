package br.com.discstrike.lobby.application;

import br.com.discstrike.lobby.domain.Invite;
import br.com.discstrike.lobby.domain.Room;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomRefusal;
import br.com.discstrike.lobby.domain.RoomRefusedException;
import br.com.discstrike.lobby.domain.RoomVisibility;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class RoomService {

    static final Duration INVITE_VALIDITY = Duration.ofHours(24);

    private final RoomRepository rooms;
    private final Clock clock;

    public RoomService(RoomRepository rooms, Clock clock) {
        this.rooms = rooms;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public RoomPage findAvailable(int page, int size) {
        return rooms.findAvailable(page, size);
    }

    @Transactional(readOnly = true)
    public Room get(UUID roomId, UUID playerId) {
        Room room = rooms.findById(roomId).orElseThrow(RoomService::notFound);
        room.requireVisibleTo(playerId);
        return room;
    }

    /** False also when the room does not exist. */
    @Transactional(readOnly = true)
    public boolean isMember(UUID roomId, UUID playerId) {
        return rooms.findById(roomId).filter(room -> room.hasMember(playerId)).isPresent();
    }

    public InvitedRoom create(UUID playerId, RoomName name, RoomVisibility visibility) {
        requireNoRoom(playerId);
        Room room = Room.open(UUID.randomUUID(), name, visibility, playerId, clock.instant());
        if (visibility == RoomVisibility.PUBLIC) {
            return new InvitedRoom(rooms.save(room), Optional.empty());
        }
        return saveWithNewInvite(room, playerId);
    }

    public Room join(UUID roomId, UUID playerId, Optional<InviteCode> inviteCode) {
        Room room = lock(roomId);
        Room joined = room.join(playerId, inviteCode.map(InviteCode::hash), clock.instant());
        if (joined.equals(room)) {
            return room;
        }
        requireNoRoom(playerId);
        return rooms.save(joined);
    }

    public void leave(UUID roomId, UUID playerId) {
        rooms.save(lock(roomId).leave(playerId));
    }

    public Room setReady(UUID roomId, UUID playerId, boolean ready) {
        return rooms.save(lock(roomId).withReady(playerId, ready));
    }

    /** Closes the room to changes; the caller creates the match in the same transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Room startMatch(UUID roomId, UUID playerId) {
        return rooms.save(lock(roomId).startMatch(playerId));
    }

    /** Reopens the room in the transaction that ends its match. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void finishMatch(UUID roomId) {
        rooms.save(lock(roomId).finishMatch());
    }

    public InvitedRoom renewInvite(UUID roomId, UUID playerId) {
        return saveWithNewInvite(lock(roomId), playerId);
    }

    private InvitedRoom saveWithNewInvite(Room room, UUID playerId) {
        InviteCode code = InviteCode.random();
        Invite invite = new Invite(code.hash(), clock.instant().plus(INVITE_VALIDITY));
        return new InvitedRoom(rooms.save(room.withInvite(playerId, invite)), Optional.of(code));
    }

    private Room lock(UUID roomId) {
        return rooms.findForUpdate(roomId).orElseThrow(RoomService::notFound);
    }

    private void requireNoRoom(UUID playerId) {
        rooms.findRoomIdOf(playerId).ifPresent(current -> {
            throw new PlayerInAnotherRoomException(current);
        });
    }

    private static RoomRefusedException notFound() {
        return new RoomRefusedException(RoomRefusal.NOT_FOUND);
    }
}

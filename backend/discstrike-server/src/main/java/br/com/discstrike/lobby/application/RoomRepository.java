package br.com.discstrike.lobby.application;

import br.com.discstrike.lobby.domain.Room;
import java.util.Optional;
import java.util.UUID;

public interface RoomRepository {

    /** Public open rooms with a free seat, newest first. */
    RoomPage findAvailable(int page, int size);

    Optional<Room> findById(UUID id);

    /** Locks the room until the end of the transaction, so that changes happen one at a time. */
    Optional<Room> findForUpdate(UUID id);

    Optional<UUID> findRoomIdOf(UUID playerId);

    /** Refuses with PLAYER_IN_ANOTHER_ROOM if a member joined another room at the same time. */
    Room save(Room room);
}

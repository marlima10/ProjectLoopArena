package br.com.discstrike.lobby.application;

import br.com.discstrike.lobby.domain.RoomRefusal;
import br.com.discstrike.lobby.domain.RoomRefusedException;
import java.util.UUID;

/** Carries the current room, so that the interface can take the player back to it. */
public class PlayerInAnotherRoomException extends RoomRefusedException {

    private static final long serialVersionUID = 1L;

    private final UUID roomId;

    public PlayerInAnotherRoomException(UUID roomId) {
        super(RoomRefusal.PLAYER_IN_ANOTHER_ROOM);
        this.roomId = roomId;
    }

    public UUID roomId() {
        return roomId;
    }
}

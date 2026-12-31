package br.com.discstrike.lobby.application;

import br.com.discstrike.lobby.domain.Room;
import java.util.Optional;

/** Room and the invite code just created for it, which cannot be read again later. */
public record InvitedRoom(Room room, Optional<InviteCode> inviteCode) {}

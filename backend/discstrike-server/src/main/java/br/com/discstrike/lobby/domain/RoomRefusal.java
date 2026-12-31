package br.com.discstrike.lobby.domain;

/** Why a room refused an action. */
public enum RoomRefusal {
    /** Also used for private rooms the player may not know about. */
    NOT_FOUND,
    NOT_A_MEMBER,
    NOT_THE_OWNER,
    FULL,
    IN_MATCH,
    NOT_PRIVATE,
    PLAYERS_NOT_READY,
    PLAYER_IN_ANOTHER_ROOM,
    INVALID_NAME
}

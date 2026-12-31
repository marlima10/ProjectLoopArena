package br.com.discstrike.match.domain;

/** Why a command of a player was refused. A refused command changes nothing. */
public enum MatchRefusal {
    COMMAND_ID_CONFLICT,
    WRONG_TURN,
    MATCH_NOT_AIMING,
    MATCH_NOT_IN_INTERVAL,
    STALE_MATCH_STATE,
    DEADLINE_EXPIRED,
    INVALID_PARAMETER,
    INVALID_POSITION,
    DISC_OVERLAP
}

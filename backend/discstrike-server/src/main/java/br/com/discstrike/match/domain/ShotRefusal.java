package br.com.discstrike.match.domain;

/** Why a launch was refused. A refused launch changes nothing. */
public enum ShotRefusal {
    COMMAND_ID_CONFLICT,
    WRONG_TURN,
    MATCH_NOT_AIMING,
    STALE_MATCH_STATE,
    DEADLINE_EXPIRED,
    INVALID_PARAMETER,
    INVALID_POSITION,
    DISC_OVERLAP
}

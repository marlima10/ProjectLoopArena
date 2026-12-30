package br.com.discstrike.engine.rules;

/** Why a launch was refused. A refused launch never consumes an attempt. */
public enum LaunchRejection {
    MATCH_NOT_AIMING,
    WRONG_TURN,
    INVALID_PARAMETER,
    INVALID_POSITION,
    DISC_OVERLAP
}

package br.com.discstrike.realtime.application;

public enum RealtimeRefusal {

    /** Also for rooms and matches that do not exist, so that their existence is not revealed. */
    NOT_ALLOWED,
    MALFORMED,
    LIMIT_EXCEEDED,
    /** The connection or the login session behind it is over. */
    SESSION_ENDED
}

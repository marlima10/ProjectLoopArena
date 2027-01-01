package br.com.discstrike.realtime.infrastructure;

import jakarta.servlet.http.HttpSession;

/**
 * Login session that opened a connection.
 *
 * @param id at the handshake; a new login in the same session changes it
 */
record LoginSession(HttpSession session, String id) {

    boolean isCurrent() {
        try {
            session.getCreationTime();
            return session.getId().equals(id);
        } catch (IllegalStateException ended) {
            return false;
        }
    }
}

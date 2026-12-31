package br.com.discstrike.lobby.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Invite of a private room. Only the hash is kept; the code is shown once, to the owner.
 *
 * @param codeHash SHA-256 of the code, in hexadecimal
 */
public record Invite(String codeHash, Instant expiresAt) {

    public Invite {
        Objects.requireNonNull(codeHash, "codeHash");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    boolean accepts(String otherHash, Instant now) {
        return codeHash.equals(otherHash) && now.isBefore(expiresAt);
    }
}

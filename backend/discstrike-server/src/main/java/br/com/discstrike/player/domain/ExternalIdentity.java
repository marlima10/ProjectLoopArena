package br.com.discstrike.player.domain;

import java.util.Objects;

/** Stable identity given by the provider. The e-mail is not part of it because it can change. */
public record ExternalIdentity(String issuer, String subject) {

    public ExternalIdentity {
        Objects.requireNonNull(issuer, "issuer");
        Objects.requireNonNull(subject, "subject");
    }
}

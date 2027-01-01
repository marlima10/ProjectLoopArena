package br.com.discstrike.auth.infrastructure;

import java.util.UUID;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

/** Session user linked to a player. */
class PlayerPrincipal extends DefaultOidcUser {

    private static final long serialVersionUID = 1L;

    private final UUID playerId;

    PlayerPrincipal(UUID playerId, OidcIdToken idToken) {
        super(AuthorityUtils.createAuthorityList("ROLE_PLAYER"), idToken);
        this.playerId = playerId;
    }

    /** Read by {@link br.com.discstrike.shared.CurrentPlayerId}. */
    public UUID getPlayerId() {
        return playerId;
    }

    /** Identifies the user in the realtime transport, which shows it to the client; the default is the provider's ID. */
    @Override
    public String getName() {
        return playerId.toString();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PlayerPrincipal principal && playerId.equals(principal.playerId);
    }

    @Override
    public int hashCode() {
        return playerId.hashCode();
    }
}

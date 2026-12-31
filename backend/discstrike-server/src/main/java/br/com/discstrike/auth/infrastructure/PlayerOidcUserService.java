package br.com.discstrike.auth.infrastructure;

import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.player.domain.Player;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;

/** Runs after Spring Security validates the ID token; its claims are enough, so user info is not requested. */
@Component
class PlayerOidcUserService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    private final PlayerService players;

    PlayerOidcUserService(PlayerService players) {
        this.players = players;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest request) {
        OidcIdToken token = request.getIdToken();
        ExternalIdentity identity = new ExternalIdentity(token.getIssuer().toString(), token.getSubject());
        Player player = players.signIn(identity, token.getPreferredUsername());
        if (!player.isActive()) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.ACCESS_DENIED);
        }
        return new PlayerPrincipal(player.id(), token);
    }
}

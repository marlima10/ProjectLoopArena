package br.com.discstrike.auth.infrastructure;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import java.util.UUID;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Session equal to the one created by the real login. */
public final class TestSession {

    private TestSession() {}

    public static RequestPostProcessor of(UUID playerId) {
        return authentication(tokenOf(playerId));
    }

    static OAuth2AuthenticationToken tokenOf(UUID playerId) {
        OidcIdToken token = OidcIdToken.withTokenValue("id-token").issuer("http://issuer").subject("subject").build();
        PlayerPrincipal principal = new PlayerPrincipal(playerId, token);
        return new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "keycloak");
    }
}

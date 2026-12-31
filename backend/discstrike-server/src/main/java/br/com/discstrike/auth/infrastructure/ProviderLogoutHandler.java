package br.com.discstrike.auth.infrastructure;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.http.HttpClient;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Ends the Keycloak session too, otherwise the next login would not ask for the password. The server calls Keycloak
 * directly, so no token or redirect reaches the browser.
 */
@Component
class ProviderLogoutHandler implements LogoutHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ProviderLogoutHandler.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final OidcProperties properties;
    private final OAuth2AuthorizedClientRepository authorizedClients;
    private final RestClient http;

    ProviderLogoutHandler(OidcProperties properties, OAuth2AuthorizedClientRepository authorizedClients) {
        this.properties = properties;
        this.authorizedClients = authorizedClients;
        JdkClientHttpRequestFactory requests =
                new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
        requests.setReadTimeout(TIMEOUT);
        this.http = RestClient.builder().requestFactory(requests).build();
    }

    @Override
    public void logout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        if (!(authentication instanceof OAuth2AuthenticationToken token)) {
            return;
        }
        OAuth2AuthorizedClient client = authorizedClients.loadAuthorizedClient(
                token.getAuthorizedClientRegistrationId(), authentication, request);
        if (client == null || client.getRefreshToken() == null) {
            return;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        form.add("refresh_token", client.getRefreshToken().getTokenValue());
        try {
            http.post().uri(properties.serverEndpoint("logout")).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().toBodilessEntity();
        } catch (RestClientException exception) {
            // The local session ends anyway. The message has no token, only the address and the status.
            LOG.warn("Identity provider session was not ended: {}", exception.getMessage());
        }
    }
}

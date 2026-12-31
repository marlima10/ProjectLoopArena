package br.com.discstrike.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.player.domain.Player;
import br.com.discstrike.shared.ServerIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.util.UriComponentsBuilder;

@ServerIntegrationTest
class AccessControlIT {

    private final String subject = UUID.randomUUID().toString();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private PlayerService players;
    @Autowired
    private PlayerOidcUserService userService;
    @Autowired
    private ClientRegistrationRepository registrations;
    @Autowired
    private JdbcTemplate jdbc;

    private Player player;

    @BeforeEach
    void createPlayer() {
        player = players.signIn(new ExternalIdentity("http://issuer", subject), "Ana");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/auth/me", "/api/v1/auth/csrf", "/api/v1/players/me", "/api/v1/unknown",
        "/actuator/env", "/actuator/heapdump", "/actuator/metrics", "/login", "/"})
    void refusesAnonymousAccessWithoutCreatingASession(String path) throws Exception {
        MvcResult result = mockMvc.perform(get(path))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andReturn();

        assertThat(result.getRequest().getSession(false)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/env", "/actuator/heapdump", "/other"})
    void refusesWhatIsNotTheApiEvenToPlayers(String path) throws Exception {
        mockMvc.perform(get(path).with(session()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void showsTheCurrentUserWithoutProviderData() throws Exception {
        String body = mockMvc.perform(get("/api/v1/auth/me").with(session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.playerId").value(player.id().toString()))
                .andExpect(jsonPath("$.displayName").value("Ana"))
                .andExpect(jsonPath("$.roles[0]").value("PLAYER"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(subject, "issuer", "id-token");
    }

    @Test
    void showsOnlyThePublicProfileOfAnotherPlayer() throws Exception {
        Player other = players.signIn(new ExternalIdentity("http://issuer", UUID.randomUUID().toString()), "Bia");

        mockMvc.perform(get("/api/v1/players/" + other.id()).with(session()))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"id\":\"%s\",\"displayName\":\"Bia\"}".formatted(other.id()),
                        JsonCompareMode.STRICT));
    }

    @Test
    void renamesOnlyTheSessionPlayer() throws Exception {
        Player other = players.signIn(new ExternalIdentity("http://issuer", UUID.randomUUID().toString()), "Bia");

        mockMvc.perform(rename("{\"displayName\":\" Carla \"}").with(session()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Carla"));
        mockMvc.perform(patch("/api/v1/players/" + other.id()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Carla\"}").with(session()).with(csrf()))
                .andExpect(status().isMethodNotAllowed());

        assertThat(nameOf(other)).isEqualTo("Bia");
    }

    @Test
    void refusesAChangeWithoutTheCsrfToken() throws Exception {
        mockMvc.perform(rename("{\"displayName\":\"Carla\"}").with(session()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mockMvc.perform(rename("{\"displayName\":\"Carla\"}").with(session()).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());

        assertThat(nameOf(player)).isEqualTo("Ana");
    }

    @Test
    void theDeliveredCsrfTokenAuthorizesTheChange() throws Exception {
        MvcResult delivered = mockMvc.perform(get("/api/v1/auth/csrf").with(session()))
                .andExpect(status().isOk()).andReturn();
        String body = delivered.getResponse().getContentAsString();
        MockHttpSession session = (MockHttpSession) delivered.getRequest().getSession(false);

        mockMvc.perform(rename("{\"displayName\":\"Carla\"}").session(session)
                        .header(JsonPath.read(body, "$.headerName"), JsonPath.<String>read(body, "$.token")))
                .andExpect(status().isOk());

        assertThat(nameOf(player)).isEqualTo("Carla");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "{\"displayName\":\"ana@example.com\"}            | INVALID_PARAMETER",
        "{}                                               | INVALID_PARAMETER",
        "{\"displayName\":\"Carla\",\"status\":\"ADMIN\"} | MALFORMED_REQUEST",
        "{                                                | MALFORMED_REQUEST",
    })
    void refusesAnInvalidProfile(String body, String code) throws Exception {
        mockMvc.perform(rename(body).with(session()).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code));

        assertThat(nameOf(player)).isEqualTo("Ana");
    }

    @ParameterizedTest
    @CsvSource({
        "/api/v1/unknown, 404, NOT_FOUND",
        "/api/v1/players/00000000-0000-0000-0000-000000000000, 404, PLAYER_NOT_FOUND",
        "/api/v1/players/not-a-uuid, 400, MALFORMED_REQUEST",
    })
    void reportsErrorsInTheDocumentedFormat(String path, int status, String code) throws Exception {
        mockMvc.perform(get(path).with(session()))
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(startsWith("urn:discstrike:problem:")))
                .andExpect(jsonPath("$.trace").doesNotExist());
    }

    @Test
    void startsTheLoginWithPkceStateAndNonce() throws Exception {
        String location = mockMvc.perform(get("/oauth2/authorization/keycloak").header("Host", "evil.example"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();

        assertThat(location).startsWith("http://localhost:8081/realms/discstrike/protocol/openid-connect/auth?");
        var parameters = UriComponentsBuilder.fromUriString(location).build().getQueryParams();
        assertThat(parameters).containsKeys("state", "nonce", "code_challenge");
        assertThat(parameters.getFirst("code_challenge_method")).isEqualTo("S256");
        assertThat(parameters.getFirst("redirect_uri")).isEqualTo("http://localhost:8080/login/oauth2/code/keycloak");
    }

    @Test
    void refusesALoginAnswerThatWasNotRequested() throws Exception {
        MvcResult result = mockMvc.perform(get("/login/oauth2/code/keycloak?code=forged&state=forged"))
                .andExpect(status().is3xxRedirection()).andReturn();

        assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("http://localhost:8080/?login=failed");
        mockMvc.perform(get("/api/v1/auth/me").session(sessionOf(result))).andExpect(status().isUnauthorized());
    }

    @Test
    void linksTheLoginToThePlayer() {
        OidcUser user = userService.loadUser(loginRequest());

        assertThat(user).isEqualTo(new PlayerPrincipal(player.id(), idToken())).hasSameHashCodeAs(player.id());
        assertThat(user).isNotEqualTo(new PlayerPrincipal(UUID.randomUUID(), idToken()));
    }

    @Test
    void refusesTheLoginOfADisabledPlayer() {
        jdbc.update("update player set status = 'DISABLED' where id = ?", player.id());
        OidcUserRequest request = loginRequest();

        assertThatThrownBy(() -> userService.loadUser(request))
                .isInstanceOf(OAuth2AuthenticationException.class);
    }

    @Test
    void logoutNeedsTheCsrfTokenAndEndsTheSession() throws Exception {
        MockHttpSession session = sessionOf(mockMvc.perform(get("/api/v1/auth/csrf").with(session())).andReturn());

        mockMvc.perform(post("/api/v1/auth/logout").session(session)).andExpect(status().isForbidden());
        assertThat(session.isInvalid()).isFalse();
        mockMvc.perform(post("/api/v1/auth/logout").session(session).with(csrf())).andExpect(status().isNoContent());
        assertThat(session.isInvalid()).isTrue();
    }

    private static MockHttpServletRequestBuilder rename(String body) {
        return patch("/api/v1/players/me").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpSession sessionOf(MvcResult result) {
        HttpSession session = result.getRequest().getSession();
        return (MockHttpSession) session;
    }

    private String nameOf(Player target) {
        return players.get(target.id()).displayName().value();
    }

    private RequestPostProcessor session() {
        PlayerPrincipal principal = new PlayerPrincipal(player.id(), idToken());
        return authentication(new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "keycloak"));
    }

    private OidcUserRequest loginRequest() {
        Instant now = Instant.now();
        return new OidcUserRequest(registrations.findByRegistrationId("keycloak"),
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access", now, now.plusSeconds(60)), idToken());
    }

    private OidcIdToken idToken() {
        return OidcIdToken.withTokenValue("id-token").issuer("http://issuer").subject(subject)
                .claim("preferred_username", "Ana").build();
    }
}

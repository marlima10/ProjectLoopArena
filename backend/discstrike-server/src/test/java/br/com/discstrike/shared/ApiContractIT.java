package br.com.discstrike.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.com.discstrike.auth.infrastructure.TestSession;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.json.JsonMapper;

/** Checks every route, so a new one is covered without changing this class. */
@ServerIntegrationTest
class ApiContractIT {

    private static final String API = "/api/v1/";
    private static final Path CONTRACT = Path.of("../../docs/openapi.json");
    private static final Path GENERATED = Path.of("target/openapi.json");

    /** Routes that answer the same to every player. Any other must receive the player of the session. */
    private static final List<String> SAME_FOR_EVERYONE =
            List.of("GET /api/v1/auth/csrf", "GET /api/v1/players/{playerId}", "GET /api/v1/rooms");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private WebApplicationContext context;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;
    @Autowired
    private JsonMapper json;

    private record Route(HttpMethod method, String path, HandlerMethod handler) {

        private String uri() {
            return path.replaceAll("\\{\\w+}", UUID.randomUUID().toString());
        }

        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    @Test
    void theDocumentedContractMatchesTheCode() throws Exception {
        // Without the security filters, which refuse this route.
        byte[] generated = MockMvcBuilders.webAppContextSetup(context).build().perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        Files.writeString(GENERATED,
                json.writerWithDefaultPrettyPrinter().writeValueAsString(json.readTree(generated)) + "\n");

        assertThat(json.readTree(Files.readString(CONTRACT, StandardCharsets.UTF_8)))
                .as("The API changed. Review the change and copy discstrike-server/target/openapi.json to docs/")
                .isEqualTo(json.readTree(generated));
    }

    @Test
    void theContractIsNotPublished() throws Exception {
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/v3/api-docs").with(TestSession.of(UUID.randomUUID()))).andExpect(status().isForbidden());
    }

    @Test
    void theErrorPageIsNotARoute() throws Exception {
        mockMvc.perform(get("/error")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/error").with(TestSession.of(UUID.randomUUID()))).andExpect(status().isForbidden());
    }

    @Test
    void everyRouteNeedsASession() throws Exception {
        for (Route route : routes()) {
            mockMvc.perform(request(route.method(), route.uri()).with(csrf()))
                    .andExpect(result -> assertThat(result.getResponse().getStatus()).as("%s", route).isEqualTo(401))
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
    }

    @Test
    void everyChangeNeedsTheCsrfToken() throws Exception {
        List<Route> changes = routes().stream().filter(route -> route.method() != HttpMethod.GET).toList();
        assertThat(changes).isNotEmpty();
        for (Route route : changes) {
            mockMvc.perform(request(route.method(), route.uri()).with(TestSession.of(UUID.randomUUID())))
                    .andExpect(result -> assertThat(result.getResponse().getStatus()).as("%s", route).isEqualTo(403))
                    .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        }
    }

    @Test
    void everyRouteDecidesByThePlayerOfTheSession() {
        assertThat(routes()).filteredOn(route -> Arrays.stream(route.handler().getMethodParameters())
                        .noneMatch(parameter -> parameter.hasParameterAnnotation(CurrentPlayerId.class)))
                .extracting(Route::toString).containsExactlyInAnyOrderElementsOf(SAME_FOR_EVERYONE);
    }

    private List<Route> routes() {
        Map<RequestMappingInfo, HandlerMethod> handlers = mappings.getHandlerMethods();
        List<Route> routes = handlers.entrySet().stream()
                .filter(entry -> entry.getValue().getBeanType().getPackageName().startsWith("br.com.discstrike"))
                // The error page is not a route: only the container reaches it.
                .filter(entry -> !ErrorController.class.isAssignableFrom(entry.getValue().getBeanType()))
                .flatMap(entry -> entry.getKey().getPatternValues().stream().flatMap(path -> methods(entry.getKey())
                        .map(method -> new Route(method, path, entry.getValue()))))
                .toList();
        assertThat(routes).isNotEmpty().allSatisfy(route -> assertThat(route.path()).startsWith(API));
        return routes;
    }

    private static Stream<HttpMethod> methods(RequestMappingInfo mapping) {
        assertThat(mapping.getMethodsCondition().getMethods()).as("%s", mapping).isNotEmpty();
        return mapping.getMethodsCondition().getMethods().stream().map(method -> method.asHttpMethod());
    }
}

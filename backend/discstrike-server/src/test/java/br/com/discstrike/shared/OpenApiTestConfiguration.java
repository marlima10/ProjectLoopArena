package br.com.discstrike.shared;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import java.util.Locale;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.web.csrf.CsrfToken;

/** Adds to the generated contract what the controllers do not show: session, CSRF, errors and the logout filter. */
@TestConfiguration(proxyBeanMethods = false)
class OpenApiTestConfiguration {

    private static final String SESSION = "session";
    private static final String CSRF = "csrf";

    static {
        SpringDocUtils.getConfig()
                .addAnnotationsToIgnore(CurrentPlayerId.class)
                .addRequestWrapperToIgnore(CsrfToken.class)
                .addHiddenRestControllers(ApiErrorController.class);
    }

    /** Stable names, such as room.join, instead of numbered ones. */
    @Bean
    GlobalOperationCustomizer namedOperations() {
        return (operation, handler) -> {
            String module = handler.getBeanType().getSimpleName().replace("Controller", "").toLowerCase(Locale.ROOT);
            return operation.tags(List.of(module)).operationId(module + "." + handler.getMethod().getName());
        };
    }

    @Bean
    GlobalOpenApiCustomizer sessionAndErrors() {
        return api -> {
            api.info(new Info().title("Loop Arena API").version("v1")
                    .description("Regras, exemplos e códigos de erro em docs/API_REST.md."));
            api.servers(List.of(new Server().url("/")));
            api.path("/api/v1/auth/logout", new PathItem().post(new Operation().tags(List.of("auth"))
                    .operationId("auth.logout")
                    .responses(new ApiResponses().addApiResponse("204", new ApiResponse().description("No Content")))));
            describeSecurity(api);
            api.getPaths().values().forEach(path -> path.readOperationsMap().forEach((method, operation) -> {
                SecurityRequirement credentials = new SecurityRequirement().addList(SESSION);
                operation.addSecurityItem(method == PathItem.HttpMethod.GET ? credentials : credentials.addList(CSRF));
                if ("shot.launch".equals(operation.getOperationId())) {
                    ApiResponse accepted = operation.getResponses().get("202");
                    operation.getResponses().addApiResponse("200", new ApiResponse()
                            .description("Comando aceito anteriormente. Retorna o mesmo lançamento e o estado atual.")
                            .content(accepted.getContent()));
                }
                if ("match.resign".equals(operation.getOperationId())) {
                    operation.getResponses().addApiResponse("202", new ApiResponse()
                            .description("Desistência gravada. Vale quando o lançamento em simulação terminar.")
                            .content(operation.getResponses().get("200").getContent()));
                }
                operation.getResponses().addApiResponse("default", problem());
            }));
        };
    }

    private static void describeSecurity(OpenAPI api) {
        if (api.getComponents() == null) {
            api.components(new Components());
        }
        api.getComponents()
                .addSecuritySchemes(SESSION, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.COOKIE).name("DISCSTRIKE_SESSION"))
                .addSecuritySchemes(CSRF, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.HEADER).name("X-CSRF-TOKEN"))
                .addSchemas("Problem", problemSchema());
    }

    private static Schema<?> problemSchema() {
        ObjectSchema schema = new ObjectSchema();
        List.of("type", "title", "detail", "code").forEach(name -> schema.addProperty(name, new StringSchema()));
        schema.addProperty("status", new IntegerSchema());
        schema.required(List.of("type", "title", "status", "detail", "code"));
        return schema;
    }

    private static ApiResponse problem() {
        return new ApiResponse().description("Erro no formato RFC 9457").content(new Content().addMediaType(
                "application/problem+json", new MediaType().schema(new Schema<Object>().$ref("Problem"))));
    }
}

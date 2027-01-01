package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.realtime.application.RealtimeRefusedException;
import br.com.discstrike.shared.ApiProblem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;
import tools.jackson.databind.json.JsonMapper;

/** ERROR frames in the format of the REST errors. The default would show the message of the exception. */
class StompErrors extends StompSubProtocolErrorHandler {

    private static final Logger LOG = LoggerFactory.getLogger(StompErrors.class);

    private final JsonMapper json;

    StompErrors(JsonMapper json) {
        this.json = json;
    }

    @Override
    protected Message<byte[]> handleInternal(
            StompHeaderAccessor error, byte[] payload, Throwable cause, StompHeaderAccessor client) {
        if (cause == null) {
            return super.handleInternal(error, payload, null, client);
        }
        ProblemDetail problem = problemOf(cause, client);
        error.setMessage(String.valueOf(problem.getProperties().get("code")));
        error.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        return super.handleInternal(error, json.writeValueAsBytes(problem), cause, client);
    }

    private static ProblemDetail problemOf(Throwable error, StompHeaderAccessor client) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            switch (cause) {
                case RealtimeRefusedException refused -> {
                    return problemOf(refused);
                }
                case CsrfException _ -> {
                    return ApiProblem.of(HttpStatus.FORBIDDEN, "CSRF_INVALID", "Pedido recusado",
                            "Atualize a página e tente novamente.");
                }
                default -> { }
            }
        }
        // Spring could not read the frame, or refused it for its order: there was no CONNECT, or there was a second one.
        if (client == null || SimpMessageHeaderAccessor.getSessionId(client.getMessageHeaders()) == null) {
            return malformed();
        }
        LOG.error("Unexpected failure in the realtime transport", error);
        return ApiProblem.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Erro interno",
                "Tente novamente em instantes.");
    }

    private static ProblemDetail problemOf(RealtimeRefusedException exception) {
        return switch (exception.refusal()) {
            case NOT_ALLOWED -> ApiProblem.of(HttpStatus.FORBIDDEN, "FORBIDDEN", "Acesso negado",
                    "Você não tem permissão para esta ação.");
            case MALFORMED -> malformed();
            case LIMIT_EXCEEDED -> ApiProblem.of(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Muitos pedidos",
                    "Aguarde alguns segundos e tente novamente.");
            case SESSION_ENDED -> ApiProblem.of(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Sessão necessária",
                    "Entre na sua conta para continuar.");
        };
    }

    private static ProblemDetail malformed() {
        return ApiProblem.of(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Pedido inválido",
                "Confira os dados enviados e tente novamente.");
    }
}

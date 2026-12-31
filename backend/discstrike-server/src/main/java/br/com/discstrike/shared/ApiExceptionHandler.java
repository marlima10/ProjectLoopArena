package br.com.discstrike.shared;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Replaces the framework messages, which are in English and may quote internal names. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return super.handleExceptionInternal(exception, problem(status), headers, status, request);
    }

    private static ProblemDetail problem(HttpStatusCode status) {
        return switch (status.value()) {
            case 404 -> ApiProblem.of(status, "NOT_FOUND", "Endereço não encontrado", "Este endereço não existe.");
            case 405 -> ApiProblem.of(status, "METHOD_NOT_ALLOWED", "Método não permitido",
                    "Este endereço não aceita este método HTTP.");
            case 415 -> ApiProblem.of(status, "UNSUPPORTED_MEDIA_TYPE", "Formato não aceito",
                    "Envie os dados em JSON.");
            default -> status.is4xxClientError()
                    ? ApiProblem.of(status, "MALFORMED_REQUEST", "Pedido inválido",
                            "Confira os dados enviados e tente novamente.")
                    : ApiProblem.of(status, "INTERNAL_ERROR", "Erro interno", "Tente novamente em instantes.");
        };
    }
}

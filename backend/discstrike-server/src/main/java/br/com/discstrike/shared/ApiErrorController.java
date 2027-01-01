package br.com.discstrike.shared;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Documented error format for the failures that reach the servlet container: unexpected exceptions, which it logs, and
 * requests refused before the controllers.
 */
@RestController
class ApiErrorController implements ErrorController {

    @RequestMapping("${spring.web.error.path:/error}")
    ProblemDetail error(HttpServletRequest request) {
        HttpStatus status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer code
                ? HttpStatus.resolve(code)
                : null;
        return ApiExceptionHandler.problem(status == null ? HttpStatus.INTERNAL_SERVER_ERROR : status);
    }
}

package br.com.discstrike.realtime.infrastructure;

import jakarta.servlet.http.HttpSession;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * Accepts only the exact origin of the application. The check of Spring also lets through requests without an origin
 * and the ones whose origin repeats the Host header.
 */
class HandshakeGuard implements HandshakeInterceptor {

    static final String LOGIN_SESSION = HandshakeGuard.class.getName() + ".loginSession";

    private final String allowedOrigin;

    HandshakeGuard(URI application) {
        this.allowedOrigin = originOf(application);
    }

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
            Map<String, Object> attributes) {
        HttpSession session = ((ServletServerHttpRequest) request).getServletRequest().getSession(false);
        boolean sameOrigin = List.of(allowedOrigin).equals(request.getHeaders().get(HttpHeaders.ORIGIN));
        if (!sameOrigin || session == null) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        attributes.put(LOGIN_SESSION, new LoginSession(session, session.getId()));
        return true;
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Exception exception) {}

    /** As browsers write it: lower case and without the default port. */
    static String originOf(URI address) {
        if (address.getScheme() == null || address.getHost() == null) {
            throw new IllegalArgumentException("Not an absolute address: " + address);
        }
        String scheme = address.getScheme().toLowerCase(Locale.ROOT);
        int port = address.getPort();
        boolean defaultPort = port == -1 || port == (scheme.equals("https") ? 443 : 80);
        return scheme + "://" + address.getHost().toLowerCase(Locale.ROOT) + (defaultPort ? "" : ":" + port);
    }
}

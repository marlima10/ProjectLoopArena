package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.realtime.application.PlayerConnections;
import br.com.discstrike.realtime.application.RealtimeRefusedException;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionIdListener;
import jakarta.servlet.http.HttpSessionListener;
import jakarta.websocket.Session;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;

/**
 * Follows each socket from the handshake to its end, and ends it together with the login session that opened it:
 * logout, expiration or a new login.
 */
@Component
class SocketLifecycle implements WebSocketHandlerDecoratorFactory, HttpSessionListener, HttpSessionIdListener {

    static final CloseStatus LOGIN_ENDED = CloseStatus.POLICY_VIOLATION.withReason("Login session ended");
    static final CloseStatus TOO_MANY = CloseStatus.POLICY_VIOLATION.withReason("Too many connections");
    /** Setting of Tomcat. The idle limit of the WebSocket API does not help: it also counts what the server sends. */
    private static final String READ_IDLE_LIMIT = "org.apache.tomcat.websocket.READ_IDLE_TIMEOUT_MS";
    private static final Logger LOG = LoggerFactory.getLogger(SocketLifecycle.class);

    private final PlayerConnections connections;
    private final long readIdleMillis;
    private final Map<String, Socket> sockets = new ConcurrentHashMap<>();

    SocketLifecycle(PlayerConnections connections, RealtimeProperties properties) {
        this.connections = connections;
        this.readIdleMillis = properties.readIdleLimit().toMillis();
    }

    /** Socket that tells whether something is being written to it, which takes long only if the client is slow. */
    private static final class Socket extends WebSocketSessionDecorator {

        private volatile boolean writing;

        private Socket(WebSocketSession delegate) {
            super(delegate);
        }

        /** One call at a time: Spring keeps the other messages waiting. */
        @Override
        public void sendMessage(WebSocketMessage<?> message) throws IOException {
            writing = true;
            try {
                super.sendMessage(message);
            } finally {
                writing = false;
            }
        }
    }

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {

            @Override
            public void afterConnectionEstablished(WebSocketSession socket) throws Exception {
                Socket tracked = new Socket(socket);
                if (opened(tracked)) {
                    super.afterConnectionEstablished(tracked);
                }
            }

            @Override
            public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) throws Exception {
                closed(socket.getId());
                super.afterConnectionClosed(socket, status);
            }
        };
    }

    /** False if the login session of the socket is over, even if the socket is still being closed. */
    boolean hasCurrentLogin(String socketId) {
        WebSocketSession socket = sockets.get(socketId);
        return socket != null && loginOf(socket).isCurrent();
    }

    /** Whether the client still has to take an earlier message. */
    boolean isWriting(String socketId) {
        Socket socket = sockets.get(socketId);
        return socket != null && socket.writing;
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent event) {
        closeSocketsOf(event.getSession().getId());
    }

    @Override
    public void sessionIdChanged(HttpSessionEvent event, String oldSessionId) {
        closeSocketsOf(oldSessionId);
    }

    private boolean opened(Socket socket) {
        limitReadIdleTime(socket.getDelegate());
        try {
            connections.open(socket.getId(), UUID.fromString(socket.getPrincipal().getName()));
        } catch (RealtimeRefusedException refused) {
            close(socket, TOO_MANY);
            return false;
        }
        sockets.put(socket.getId(), socket);
        // From here on the end of the login session finds the socket; it may have ended just before.
        if (!loginOf(socket).isCurrent()) {
            close(socket, LOGIN_ENDED);
        }
        if (!socket.isOpen()) {
            closed(socket.getId());
            return false;
        }
        return true;
    }

    private void closed(String socketId) {
        sockets.remove(socketId);
        connections.close(socketId);
    }

    private void closeSocketsOf(String loginSessionId) {
        sockets.values().stream()
                .filter(socket -> loginOf(socket).id().equals(loginSessionId))
                .forEach(socket -> close(socket, LOGIN_ENDED));
    }

    private void limitReadIdleTime(WebSocketSession socket) {
        if (socket instanceof NativeWebSocketSession container
                && container.getNativeSession(Session.class) instanceof Session session) {
            session.getUserProperties().put(READ_IDLE_LIMIT, readIdleMillis);
        }
    }

    private static LoginSession loginOf(WebSocketSession socket) {
        return (LoginSession) socket.getAttributes().get(HandshakeGuard.LOGIN_SESSION);
    }

    private static void close(WebSocketSession socket, CloseStatus status) {
        try {
            socket.close(status);
        } catch (IOException exception) {
            LOG.debug("Socket {} was already broken", socket.getId(), exception);
        }
    }
}

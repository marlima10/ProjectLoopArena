package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.realtime.application.PlayerConnections;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ExecutorChannelInterceptor;

/**
 * Drops the events that a subscriber is no longer allowed to read. Only events are dropped: the other frames carry no
 * data of rooms or matches, and an ERROR still has to explain the end of the connection.
 */
class OutboundGuard implements ExecutorChannelInterceptor {

    private final PlayerConnections connections;
    private final SocketLifecycle sockets;

    OutboundGuard(PlayerConnections connections, SocketLifecycle sockets) {
        this.connections = connections;
        this.sockets = sockets;
    }

    /**
     * Only here, and not when the event is published, because the login session or the membership may end while it
     * waits in the queue of the executor.
     */
    @Override
    public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
        MessageHeaders headers = message.getHeaders();
        boolean event = SimpMessageHeaderAccessor.getMessageType(headers) == SimpMessageType.MESSAGE;
        return event && !mayReceive(headers) ? null : message;
    }

    private boolean mayReceive(MessageHeaders headers) {
        String connectionId = SimpMessageHeaderAccessor.getSessionId(headers);
        return sockets.hasCurrentLogin(connectionId)
                && connections.mayReceive(connectionId, SimpMessageHeaderAccessor.getDestination(headers));
    }
}

package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.realtime.application.PlayerConnections;
import br.com.discstrike.realtime.application.RealtimeRefusal;
import br.com.discstrike.realtime.application.RealtimeRefusedException;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;

/**
 * Everything a client sends passes here before the broker. Only the listed frames are accepted: a client never
 * publishes, because commands go through REST.
 */
class InboundGuard implements ChannelInterceptor {

    private final PlayerConnections connections;
    private final SocketLifecycle sockets;

    InboundGuard(PlayerConnections connections, SocketLifecycle sockets) {
        this.connections = connections;
        this.sockets = sockets;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        MessageHeaders headers = message.getHeaders();
        String connectionId = SimpMessageHeaderAccessor.getSessionId(headers);
        SimpMessageType type = SimpMessageHeaderAccessor.getMessageType(headers);
        if (type == SimpMessageType.DISCONNECT) {
            // Sent by the client or by the server itself after the socket closes.
            connections.close(connectionId);
            return message;
        }
        if (!sockets.hasCurrentLogin(connectionId)) {
            throw new RealtimeRefusedException(RealtimeRefusal.SESSION_ENDED);
        }
        connections.frameReceived(connectionId);
        switch (type) {
            case CONNECT, HEARTBEAT -> { }
            case SUBSCRIBE -> connections.subscribe(connectionId,
                    SimpMessageHeaderAccessor.getSubscriptionId(headers),
                    SimpMessageHeaderAccessor.getDestination(headers));
            case UNSUBSCRIBE ->
                    connections.unsubscribe(connectionId, SimpMessageHeaderAccessor.getSubscriptionId(headers));
            case null, default -> throw new RealtimeRefusedException(RealtimeRefusal.NOT_ALLOWED);
        }
        return message;
    }
}

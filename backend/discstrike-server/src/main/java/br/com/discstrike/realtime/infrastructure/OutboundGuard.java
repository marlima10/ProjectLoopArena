package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.realtime.application.PlayerConnections;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.OrderedMessageChannelDecorator;
import org.springframework.messaging.support.ExecutorChannelInterceptor;

/**
 * Drops the events that a subscriber is no longer allowed to read and the frames that would wait for a slow one. The
 * other messages carry no data of rooms or matches, and an ERROR still has to explain the end of the connection.
 */
class OutboundGuard implements ExecutorChannelInterceptor {

    /** Header of a message that is not worth sending late. */
    static final String PERISHABLE = OutboundGuard.class.getName() + ".perishable";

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
        if (!event || !wouldWait(headers) && mayReceive(headers)) {
            return message;
        }
        releaseNext(message);
        return null;
    }

    /** The broker sends the messages of a connection one by one, and does not notice by itself that one was dropped. */
    private static void releaseNext(Message<?> dropped) {
        Runnable next = OrderedMessageChannelDecorator.getNextMessageTask(dropped);
        if (next != null) {
            next.run();
        }
    }

    /** By the time it was sent, newer frames would exist. Nothing waits behind a slow client but the events. */
    private boolean wouldWait(MessageHeaders headers) {
        return headers.containsKey(PERISHABLE)
                && sockets.isWriting(SimpMessageHeaderAccessor.getSessionId(headers));
    }

    private boolean mayReceive(MessageHeaders headers) {
        String connectionId = SimpMessageHeaderAccessor.getSessionId(headers);
        return sockets.hasCurrentLogin(connectionId)
                && connections.mayReceive(connectionId, SimpMessageHeaderAccessor.getDestination(headers));
    }
}

package br.com.discstrike.realtime.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.com.discstrike.realtime.application.PlayerConnections;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;

/** The session or the membership ends while a message waits in the queue, which a real socket cannot produce on demand. */
class OutboundGuardTest {

    private static final String ROOM_EVENTS = "/topic/rooms/" + new UUID(1, 1) + "/events";

    private final PlayerConnections connections = mock();
    private final SocketLifecycle sockets = mock();
    private final Queue<Runnable> queue = new ArrayDeque<>();
    private final List<Message<?>> delivered = new ArrayList<>();
    private final ExecutorSubscribableChannel channel = new ExecutorSubscribableChannel(queue::add);

    @BeforeEach
    void openASession() {
        when(connections.mayReceive(any(), any())).thenReturn(true);
        when(sockets.hasCurrentLogin("socket")).thenReturn(true);
        channel.addInterceptor(new OutboundGuard(connections, sockets));
        channel.subscribe(delivered::add);
    }

    @Test
    void anEventInTheQueueIsDroppedWhenTheSessionEnds() {
        Message<?> before = send(SimpMessageType.MESSAGE);
        queue.remove().run();
        send(SimpMessageType.MESSAGE);
        when(sockets.hasCurrentLogin("socket")).thenReturn(false);
        queue.remove().run();

        assertThat(delivered).containsExactly(before);
    }

    @Test
    void aRoomEventInTheQueueIsDroppedWhenThePlayerLeavesTheRoom() {
        send(SimpMessageType.MESSAGE);
        when(connections.mayReceive("socket", ROOM_EVENTS)).thenReturn(false);
        queue.remove().run();

        assertThat(delivered).isEmpty();
        verify(connections, times(1)).mayReceive("socket", ROOM_EVENTS);
    }

    @Test
    void theEndOfTheConnectionIsStillAnnounced() {
        when(sockets.hasCurrentLogin("socket")).thenReturn(false);

        Message<?> end = send(SimpMessageType.DISCONNECT_ACK);
        queue.remove().run();

        assertThat(delivered).containsExactly(end);
    }

    private Message<?> send(SimpMessageType type) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(type);
        headers.setSessionId("socket");
        headers.setDestination(ROOM_EVENTS);
        Message<?> message = MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
        channel.send(message);
        return message;
    }
}

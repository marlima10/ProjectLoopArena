package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.shared.TopicPublisher;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/** The broker only puts the message in the queue of each connection, so the caller never waits for the network. */
@Component
class StompTopicPublisher implements TopicPublisher {

    private final SimpMessagingTemplate broker;

    StompTopicPublisher(SimpMessagingTemplate broker) {
        this.broker = broker;
    }

    @Override
    public void publish(String topic, Object message) {
        broker.convertAndSend(topic, message);
    }

    @Override
    public void publishPerishable(String topic, Object message) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create();
        // Not a native header, so it stays in the server.
        headers.setHeader(OutboundGuard.PERISHABLE, true);
        broker.convertAndSend(topic, message, headers.getMessageHeaders());
    }
}

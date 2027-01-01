package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.realtime.application.PlayerConnections;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.messaging.web.csrf.XorCsrfChannelInterceptor;
import org.springframework.security.messaging.web.socket.server.CsrfTokenHandshakeInterceptor;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import tools.jackson.databind.json.JsonMapper;

/**
 * STOMP over WebSocket for the browser of the same origin (docs/WEBSOCKET.md). The user is the one of the login
 * session; the security filters already refused who has none.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
class WebSocketConfiguration implements WebSocketMessageBrokerConfigurer {

    private final RealtimeProperties properties;
    private final PlayerConnections connections;
    private final SocketLifecycle sockets;
    private final JsonMapper json;
    private final Executor outboundExecutor;
    private final TaskScheduler heartbeatScheduler;

    WebSocketConfiguration(
            RealtimeProperties properties, PlayerConnections connections, SocketLifecycle sockets, JsonMapper json,
            @Qualifier("realtimeOutboundExecutor") Executor outboundExecutor,
            // Created by the configuration that receives this one.
            @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler heartbeatScheduler) {
        this.properties = properties;
        this.connections = connections;
        this.sockets = sockets;
        this.json = json;
        this.outboundExecutor = outboundExecutor;
        this.heartbeatScheduler = heartbeatScheduler;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws")
                .setAllowedOrigins(HandshakeGuard.originOf(properties.allowedOrigin()))
                .addInterceptors(
                        new HandshakeGuard(properties.allowedOrigin()), new CsrfTokenHandshakeInterceptor());
        registry.setErrorHandler(new StompErrors(json));
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.setMessageSizeLimit(Math.toIntExact(properties.messageSizeLimit().toBytes()))
                .setSendTimeLimit(Math.toIntExact(properties.sendTimeLimit().toMillis()))
                .setSendBufferSizeLimit(Math.toIntExact(properties.sendBufferLimit().toBytes()))
                .addDecoratorFactory(sockets);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        long heartbeat = properties.heartbeat().toMillis();
        // Otherwise the threads that send could invert the events of a connection.
        registry.setPreservePublishOrder(true);
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[] {heartbeat, heartbeat})
                .setTaskScheduler(heartbeatScheduler);
    }

    /** Runs in the thread of the connection, which keeps its frames in order and its refusals visible to it. */
    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.executor(new SyncTaskExecutor())
                .interceptors(new InboundGuard(connections, sockets), new XorCsrfChannelInterceptor());
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.executor(outboundExecutor).interceptors(new OutboundGuard(connections, sockets));
    }
}

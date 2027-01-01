package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.realtime.application.ConnectionLimits;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of the WebSocket transport.
 *
 * @param allowedOrigin address of the application; only its scheme, host and port are used
 * @param heartbeat interval offered to the client, in both directions
 * @param readIdleLimit time without receiving anything after which the connection is closed
 * @param sendTimeLimit longest time to send one message before giving up on the connection
 * @param sendBufferLimit data waiting for a slow client before giving up on the connection
 */
@Validated
@ConfigurationProperties("discstrike.realtime")
record RealtimeProperties(
        @NotNull URI allowedOrigin,
        @NotNull Duration heartbeat,
        @NotNull Duration readIdleLimit,
        @NotNull DataSize messageSizeLimit,
        @NotNull Duration sendTimeLimit,
        @NotNull DataSize sendBufferLimit,
        @NotNull ConnectionLimits limits) {}

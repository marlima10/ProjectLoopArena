package br.com.discstrike.realtime.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.discstrike.realtime.infrastructure.RealtimeScenario.Table;
import java.time.Duration;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** A client that vanished without closing the socket. The limit is shorter, and Tomcat checks it every 10 s. */
@RealtimeIntegrationTest
@TestPropertySource(properties = "discstrike.realtime.read-idle-limit=3s")
class SilentConnectionIT {

    private static final int GOING_AWAY = 1001;
    private static final Duration LIMIT = Duration.ofSeconds(25);

    @Autowired
    private RealtimeScenario scenario;

    @Test
    void whoSendsNothingIsDisconnectedAndWhoSendsHeartbeatsIsNot() throws Exception {
        Table table = scenario.startMatch();
        String events = "/topic/matches/" + table.matchId() + "/events";
        try (StompTestClient silent = scenario.connect(table.owner());
                StompTestClient alive = scenario.connect(table.guest());
                StompTestClient neverConnected = scenario.open(scenario.login(table.guest()))) {
            silent.subscribe("1", events);
            alive.subscribe("1", events);
            Thread heartbeats = Thread.ofVirtual().start(() -> {
                while (!Thread.interrupted() && alive.heartbeat()) {
                    LockSupport.parkNanos(Duration.ofSeconds(1).toNanos());
                }
            });

            assertThat(silent.closeCode(LIMIT)).isEqualTo(GOING_AWAY);
            assertThat(neverConnected.closeCode(LIMIT)).isEqualTo(GOING_AWAY);

            scenario.waitUntilAway(table, table.owner());
            assertThat(alive.staysOpenFor(Duration.ofMillis(200))).isTrue();
            assertThat(scenario.awaySince(table, table.guest())).isEmpty();
            heartbeats.interrupt();
            heartbeats.join();
        }
    }
}

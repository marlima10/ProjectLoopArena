package br.com.discstrike.match.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.application.AttendanceRepository;
import br.com.discstrike.match.application.MatchCoordinator;
import br.com.discstrike.match.application.MatchRepository;
import br.com.discstrike.match.application.MatchService;
import br.com.discstrike.match.application.ShotPlayback;
import br.com.discstrike.match.application.ShotRepository;
import br.com.discstrike.match.application.ShotRunner;
import br.com.discstrike.match.application.ShotService;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionOperations;

/** The whole server finds by itself a shot left by another process. */
@ServerIntegrationTest
@TestPropertySource(properties = "discstrike.match.shot-recovery.enabled=true")
class ShotRecoverySchedulerIT {

    @Autowired
    private MatchRepository matches;
    @Autowired
    private MatchCoordinator coordinator;
    @Autowired
    private ShotRepository shots;
    @Autowired
    private AttendanceRepository attendances;
    @Autowired
    private RoomService rooms;
    @Autowired
    private PlayerService players;
    @Autowired
    private MatchEngine engine;
    @Autowired
    private MatchRules rules;
    @Autowired
    private PhysicsConfig physics;
    @Autowired
    private TransactionOperations transaction;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void anInterruptedShotIsSettled() throws Exception {
        UUID red = newPlayer();
        UUID blue = newPlayer();
        UUID room = rooms.create(red, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, blue, Optional.empty());
        rooms.setReady(room, red, true);
        rooms.setReady(room, blue, true);
        Clock clock = Clock.systemUTC();
        MatchService starting = new MatchService(rooms, matches, engine, rules, physics, () -> Team.RED, clock);
        UUID match = transaction.execute(_ -> starting.start(room, red)).id();
        ShotRunner stopped = new ShotRunner(coordinator, shots, attendances, rules, clock, ShotPlayback.IMMEDIATE,
                _ -> { });
        UUID shot = new ShotService(coordinator, shots, attendances, stopped, rules, clock).launch(match, red,
                new LaunchRequest(UUID.randomUUID(), 0, new BigDecimal("125"), new BigDecimal("635"), BigDecimal.ZERO,
                        new BigDecimal("3"), BigDecimal.ZERO)).shotId();

        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while ("ACCEPTED".equals(status(shot))) {
            assertThat(System.nanoTime()).as("the server never recovered the shot").isLessThan(limit);
            Thread.sleep(20);
        }

        assertThat(status(shot)).isEqualTo("SETTLED");
        assertThat(matches.findById(match).orElseThrow().stateVersion()).isEqualTo(2);
    }

    private String status(UUID shot) {
        return jdbc.queryForObject("select status from shot where id = ?", String.class, shot);
    }

    private UUID newPlayer() {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), "Ana").id();
    }
}

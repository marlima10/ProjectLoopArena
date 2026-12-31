package br.com.discstrike.match.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.application.MatchRepository;
import br.com.discstrike.match.application.MatchService;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionOperations;

/** The whole server acts by itself. Facts are dated in the past, so nothing waits for the official times. */
@ServerIntegrationTest
@TestPropertySource(properties = "discstrike.match.deadline-scheduler.enabled=true")
class MatchDeadlineSchedulerIT {

    @Autowired
    private MatchRepository matches;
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
    void anExpiredTurnLosesOneAttempt() throws Exception {
        UUID match = startAMatch(Duration.ofSeconds(45));

        waitUntil("select count(*) > 0 from shot where match_id = ? and kind = 'TIMEOUT'", match);

        assertThat(jdbc.queryForObject(
                "select deadline_at > now() + interval '20 seconds' from match where id = ?", Boolean.class, match))
                .as("the next turn has its own time").isTrue();
        assertThat(jdbc.queryForObject("select count(*) from shot where match_id = ?", Integer.class, match))
                .isEqualTo(1);
    }

    @Test
    void anAbsenceEndsTheMatch() throws Exception {
        UUID match = startAMatch(Duration.ZERO);
        jdbc.update("update match_player set disconnected_at = now() - interval '61 seconds' "
                + "where match_id = ? and team = 'RED'", match);

        waitUntil("select end_reason = 'DISCONNECTED' and winner_team = 'BLUE' from match where id = ?", match);
    }

    private UUID startAMatch(Duration ago) {
        UUID owner = newPlayer();
        UUID guest = newPlayer();
        UUID room = rooms.create(owner, new RoomName("Sala"), RoomVisibility.PUBLIC).room().id();
        rooms.join(room, guest, Optional.empty());
        rooms.setReady(room, owner, true);
        rooms.setReady(room, guest, true);
        MatchService starting = new MatchService(rooms, matches, engine, rules, physics, () -> Team.RED,
                Clock.offset(Clock.systemUTC(), ago.negated()));
        return transaction.execute(_ -> starting.start(room, owner)).id();
    }

    private void waitUntil(String condition, UUID match) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!Boolean.TRUE.equals(jdbc.queryForObject(condition, Boolean.class, match))) {
            assertThat(System.nanoTime()).as("the server never did it").isLessThan(limit);
            Thread.sleep(20);
        }
    }

    private UUID newPlayer() {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), "Ana").id();
    }
}

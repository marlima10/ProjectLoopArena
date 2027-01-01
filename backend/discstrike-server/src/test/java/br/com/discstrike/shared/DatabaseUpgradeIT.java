package br.com.discstrike.shared;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Not transactional, because migrations commit; it works in a schema of its own. */
@ServerIntegrationTest
class DatabaseUpgradeIT {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;

    @AfterEach
    void removeSchema() {
        jdbc.execute("drop schema if exists upgrade cascade");
    }

    @Test
    void upgradesAnExistingDatabaseWithoutLosingData() {
        migrateTo("1");
        jdbc.execute("""
                insert into upgrade.player (id, oidc_issuer, oidc_subject, display_name)
                values (gen_random_uuid(), 'issuer', 'one', 'Um')""");

        migrateTo("latest");

        assertThat(count("player")).isEqualTo(1);
        assertThat(count("match")).isZero();
    }

    /** The first room has a match in progress; the match of the second one ended before rooms were reopened. */
    @Test
    void reopensOnlyTheRoomsWhoseMatchIsOver() {
        migrateTo("3");
        jdbc.execute("""
                insert into upgrade.player (id, oidc_issuer, oidc_subject, display_name)
                    select lpad(n::text, 32, '0')::uuid, 'issuer', n::text, 'Ana' from generate_series(1, 4) n;
                insert into upgrade.room (id, owner_player_id, name, visibility, status) values
                    (lpad('10', 32, '0')::uuid, lpad('1', 32, '0')::uuid, 'Sala', 'PUBLIC', 'IN_MATCH'),
                    (lpad('20', 32, '0')::uuid, lpad('3', 32, '0')::uuid, 'Sala', 'PUBLIC', 'IN_MATCH');
                insert into upgrade.room_member (room_id, player_id, seat, ready) values
                    (lpad('10', 32, '0')::uuid, lpad('1', 32, '0')::uuid, 1, true),
                    (lpad('10', 32, '0')::uuid, lpad('2', 32, '0')::uuid, 2, true),
                    (lpad('20', 32, '0')::uuid, lpad('3', 32, '0')::uuid, 1, true),
                    (lpad('20', 32, '0')::uuid, lpad('4', 32, '0')::uuid, 2, true);
                insert into upgrade.match (id, room_id, status, ruleset_version, physics_version, physics_config, starter_team,
                        current_team, deadline_at, end_reason, ended_at) values
                    (gen_random_uuid(), lpad('10', 32, '0')::uuid, 'AIMING', 'r', 'p', '{}', 'RED', 'RED', now(),
                        null, null),
                    (gen_random_uuid(), lpad('20', 32, '0')::uuid, 'ABANDONED', 'r', 'p', '{}', 'RED', 'RED', null,
                        'PHYSICS_FAILURE', now());""");

        migrateTo("latest");

        assertThat(jdbc.queryForList("""
                select r.status || ' ' || r.version || ' ' || bool_or(m.ready)
                from upgrade.room r join upgrade.room_member m on m.room_id = r.id
                group by r.id order by r.id""", String.class)).containsExactly("IN_MATCH 0 true", "OPEN 1 false");
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).schemas("upgrade").target(version).load().migrate();
    }

    private Integer count(String table) {
        return jdbc.queryForObject("select count(*) from upgrade." + table, Integer.class);
    }
}

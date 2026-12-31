package br.com.discstrike.shared;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Not transactional, because migrations commit; it works in a schema of its own. */
@SpringBootTest(webEnvironment = WebEnvironment.NONE)
@Import(PostgresTestConfiguration.class)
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

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).schemas("upgrade").target(version).load().migrate();
    }

    private Integer count(String table) {
        return jdbc.queryForObject("select count(*) from upgrade." + table, Integer.class);
    }
}

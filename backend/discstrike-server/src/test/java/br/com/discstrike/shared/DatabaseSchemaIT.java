package br.com.discstrike.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Each test starts from a match in its first turn and is rolled back at the end. Other tests leave their matches. */
@ServerIntegrationTest
@Transactional
class DatabaseSchemaIT {

    private static final String PLAYERS_AND_ROOM = """
            insert into player (id, oidc_issuer, oidc_subject, display_name) values
                (uuid(1), 'issuer', 'one', 'Um'), (uuid(2), 'issuer', 'two', 'Dois'), (uuid(3), 'issuer', 'three', 'Três');
            insert into room (id, owner_player_id, name, visibility) values (uuid(10), uuid(1), 'Sala', 'PUBLIC');
            insert into room_member (room_id, player_id, seat) values (uuid(10), uuid(1), 1), (uuid(10), uuid(2), 2);
            """;
    private static final String MATCH = """
            insert into match (id, room_id, status, ruleset_version, physics_version, physics_config,
                    starter_team, current_team, deadline_at)
                values (uuid(20), uuid(10), 'AIMING', 'digital-0.3', 'java-1', '{}', 'RED', 'RED', now());
            insert into match_player (id, match_id, player_id, team) values
                (uuid(21), uuid(20), uuid(1), 'RED'), (uuid(22), uuid(20), uuid(2), 'BLUE');
            insert into round (id, match_id, number, starter_team, red_side)
                values (uuid(30), uuid(20), 1, 'RED', 'LEFT');
            """;
    private static final String LAUNCH = """
            insert into shot (id, match_id, round_id, match_player_id, team, team_attempt, kind, command_id, body_hash,
                    request_state_version, accepted_state_version, x_mm, y_mm, angle_deg, power_pct, spin_deg_s, status)
                values (uuid(%d), uuid(20), uuid(30), uuid(%d), '%s', %d, 'LAUNCH', uuid(%d), sha256('body'),
                    0, %d, 125, 635, 0, 68.5, 0, 'ACCEPTED');
            """;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void startMatch() {
        execute(PLAYERS_AND_ROOM + MATCH);
    }

    @Test
    void createsTheModelledTables() {
        assertThat(jdbc.queryForList("""
                select table_name from information_schema.tables
                where table_schema = 'public' and table_name <> 'flyway_schema_history'""", String.class))
                .containsExactlyInAnyOrder("player", "room", "room_member", "match", "match_player", "round", "shot",
                        "match_checkpoint", "match_event");
    }

    @Test
    void indexesEveryForeignKey() {
        assertThat(jdbc.queryForList("""
                select c.conname from pg_constraint c
                where c.contype = 'f' and c.connamespace = 'public'::regnamespace and not exists (
                    select 1 from pg_index i where i.indrelid = c.conrelid and i.indkey[0] = c.conkey[1])""",
                String.class)).isEmpty();
    }

    @Test
    void acceptsAWholeShotLifecycle() {
        assertThatCode(() -> execute(launch(40, 21, "RED", 1, 100, 1) + """
                update match set status = 'SIMULATING', deadline_at = null, state_version = 1
                    where id = uuid(20);
                update shot set status = 'SETTLED', settled_at = now(), result = '{"score": 5}' where id = uuid(40);
                update match set status = 'AIMING', current_team = 'BLUE', deadline_at = now(), state_version = 2
                    where id = uuid(20);
                insert into match_checkpoint (id, match_id, state_version, last_event_seq, last_settled_shot_id, state)
                    values (uuid(50), uuid(20), 2, 1, uuid(40), '{}');
                insert into match_event (id, match_id, event_seq, state_version, event_type, payload)
                    values (uuid(60), uuid(20), 1, 2, 'SHOT_SETTLED', '{}');
                insert into shot (id, match_id, round_id, match_player_id, team, team_attempt, kind,
                        accepted_state_version, status, settled_at)
                    values (uuid(41), uuid(20), uuid(30), uuid(22), 'BLUE', 1, 'TIMEOUT', 3, 'SETTLED', now());
                """)).doesNotThrowAnyException();
    }

    @Test
    void aVoidedShotGivesTheAttemptBack() {
        execute(launch(40, 21, "RED", 1, 100, 1) + "update shot set status = 'VOIDED', settled_at = now() where id = uuid(40);");

        assertThatCode(() -> execute(launch(41, 21, "RED", 1, 101, 3))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({
        // id, player, team, attempt, command, version, violated constraint
        "41, 21, RED, 2, 100, 2, shot_command_key",
        "41, 21, RED, 2, 101, 1, shot_state_version_key",
        "41, 21, RED, 1, 101, 2, shot_attempt_key",
        "41, 22, RED, 2, 101, 2, shot_player_fkey",
    })
    void refusesAConflictingShot(int id, int player, String team, int attempt, int command, int version, String name) {
        execute(launch(40, 21, "RED", 1, 100, 1)
                + "update shot set status = 'SETTLED', settled_at = now(), result = '{}' where id = uuid(40);");

        assertRefused(launch(id, player, team, attempt, command, version), name);
    }

    @Test
    void refusesASecondShotWhileOneIsPending() {
        execute(launch(40, 21, "RED", 1, 100, 1));

        assertRefused(launch(41, 22, "BLUE", 1, 101, 2), "shot_pending_key");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "x_mm = 'NaN'                                      | shot_launch_range_check",
        "power_pct = 100.001                               | shot_launch_range_check",
        "spin_deg_s = null                                 | shot_launch_fields_check",
        "body_hash = 'short'                               | shot_body_hash_check",
        "kind = 'TIMEOUT'                                  | shot_launch_fields_check",
        "status = 'SETTLED', settled_at = now()            | shot_result_check",
        "status = 'VOIDED'                                 | shot_settled_at_check",
        "status = 'DONE'                                   | shot_status_check",
    })
    void refusesAnInconsistentShot(String change, String constraint) {
        execute(launch(40, 21, "RED", 1, 100, 1));

        assertRefused("update shot set " + change + " where id = uuid(40)", constraint);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "status = 'SIMULATING'                                                                    | match_deadline_check",
        "deadline_at = null                                                                       | match_deadline_check",
        "status = 'FINISHED', deadline_at = null, end_reason = 'ROUNDS_WON', winner_team = 'RED'  | match_ended_at_check",
        "status = 'FINISHED', deadline_at = null, ended_at = now(), winner_team = 'RED'           | match_result_check",
        "status = 'FINISHED', deadline_at = null, ended_at = now(), end_reason = 'ROUNDS_WON'     | match_result_check",
        "status = 'ABANDONED', deadline_at = null, ended_at = now()                               | match_result_check",
        "status = 'ABANDONED', deadline_at = null, ended_at = now(), end_reason = 'RESIGNED'      | match_result_check",
        "winner_team = 'RED'                                                                      | match_result_check",
        "current_team = 'GREEN'                                                                   | match_teams_check",
        "round_no = 6                                                                             | match_round_no_check",
        "physics_config = '[]'                                                                    | match_physics_config_check",
    })
    void refusesAnInconsistentMatch(String change, String constraint) {
        assertRefused("update match set " + change + " where id = uuid(20)", constraint);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "status = 'FINISHED', end_reason = 'ROUNDS_WON', winner_team = 'RED'",
        "status = 'ABANDONED', end_reason = 'RESIGNED', winner_team = 'BLUE'",
        "status = 'ABANDONED', end_reason = 'DISCONNECTED', winner_team = 'BLUE'",
        "status = 'ABANDONED', end_reason = 'DISCONNECTED'",
        "status = 'ABANDONED', end_reason = 'PHYSICS_FAILURE'",
    })
    void acceptsEveryDocumentedMatchEnding(String ending) {
        assertThatCode(() -> execute("update match set deadline_at = null, ended_at = now(), " + ending
                + " where id = uuid(20)"))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "insert into player (id, oidc_issuer, oidc_subject, display_name) values (uuid(4), 'issuer', 'one', 'X') | player_identity_key",
        "update player set display_name = '  '                                                    | player_display_name_check",
        "insert into room_member (room_id, player_id, seat) values (uuid(10), uuid(3), 2)         | room_member_seat_key",
        "insert into room_member (room_id, player_id, seat) values (uuid(10), uuid(3), 3)         | room_member_seat_check",
        "insert into room_member (room_id, player_id, seat) values (uuid(10), uuid(1), 2)         | room_member_pkey",
        "insert into room (id, owner_player_id, name, visibility) values (uuid(11), uuid(3), 'Outra', 'PUBLIC'); insert into room_member (room_id, player_id, seat) values (uuid(11), uuid(1), 1) | room_member_player_key",
        "update room set invite_code_hash = sha256('x'), invite_expires_at = now()                | room_invite_check",
        "update room set visibility = 'PRIVATE', invite_code_hash = sha256('x')                   | room_invite_check",
        "update room set visibility = 'PRIVATE', invite_expires_at = now()                        | room_invite_check",
        "update room set visibility = 'PRIVATE', invite_code_hash = 'plain', invite_expires_at = now() | room_invite_check",
        "delete from player where id = uuid(1)                                                    | room_owner_fkey",
        "update round set status = 'FINISHED', ended_at = now()                                   | round_result_check",
        "update round set winner_team = 'RED'                                                     | round_result_check",
        "update round set red_score = -1                                                          | round_counters_check",
        "update match_player set team = 'RED'                                                     | match_player_order_key",
        "insert into match_event (id, match_id, event_seq, state_version, event_type, payload) values (uuid(60), uuid(20), 1, 1, 'GAME_STATE_UPDATED', '{}') | match_event_type_check",
    })
    void refusesInvalidData(String sql, String constraint) {
        assertRefused(sql, constraint);
    }

    @Test
    void refusesASecondActiveMatchInTheRoom() {
        assertRefused(MATCH.replace("uuid(20)", "uuid(70)"), "match_active_room_key");
    }

    private static String launch(int id, int player, String team, int attempt, int command, int version) {
        return LAUNCH.formatted(id, player, team, attempt, command, version);
    }

    private void assertRefused(String sql, String constraint) {
        assertThatThrownBy(() -> execute(sql))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"" + constraint + "\"");
    }

    /** Runs the statements with uuid(n) as a readable fixed identifier. */
    private void execute(String sql) {
        jdbc.execute(sql.replaceAll("uuid\\((\\d+)\\)", "lpad('$1', 32, '0')::uuid"));
    }
}

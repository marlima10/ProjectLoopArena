package br.com.discstrike.match.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class MatchTest {

    private static final UUID ONE = new UUID(0, 1);
    private static final UUID TWO = new UUID(0, 2);
    private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");
    private static final PhysicsConfig PHYSICS = PhysicsConfig.java1();
    private static final List<MatchPlayer> PLAYERS =
            List.of(new MatchPlayer(ONE, Team.RED), new MatchPlayer(TWO, Team.BLUE));

    private final MatchEngine engine = new MatchEngine(PHYSICS, MatchRules.digital03());

    @ParameterizedTest
    @EnumSource
    void theDrawnTeamHasTheFirstTurn(Team starter) {
        MatchState initial = engine.start(starter);

        MatchTransition started = start(PLAYERS, initial);

        Match match = started.match();
        Instant deadline = NOW.plusSeconds(45);
        assertThat(match.starter()).isEqualTo(starter);
        assertThat(match.state()).isEqualTo(initial);
        assertThat(match.deadlineAt()).contains(deadline);
        assertThat(started.events()).containsExactly(
                new MatchEvent.MatchStarted(match),
                new MatchEvent.RoundStarted(1, Side.LEFT, starter),
                new MatchEvent.TurnStarted(starter, starter == Team.RED ? ONE : TWO, deadline, 8));
    }

    @Test
    void eventsAreNumberedFromOne() {
        MatchTransition started = start(PLAYERS, engine.start(Team.RED));

        assertThat(started.firstEventSeq()).isEqualTo(1);
        assertThat(started.match().lastEventSeq()).isEqualTo(started.events().size());
    }

    static Stream<List<MatchPlayer>> invalidPlayers() {
        return Stream.of(
                List.of(new MatchPlayer(ONE, Team.RED)),
                List.of(new MatchPlayer(ONE, Team.RED), new MatchPlayer(TWO, Team.RED)),
                List.of(new MatchPlayer(ONE, Team.RED), new MatchPlayer(ONE, Team.BLUE)));
    }

    @ParameterizedTest
    @MethodSource("invalidPlayers")
    void needsOneDifferentPlayerPerTeam(List<MatchPlayer> players) {
        MatchState initial = engine.start(Team.RED);

        assertThatThrownBy(() -> start(players, initial)).isInstanceOf(IllegalArgumentException.class);
    }

    private static MatchTransition start(List<MatchPlayer> players, MatchState initial) {
        return Match.start(new UUID(0, 20), new UUID(0, 10), "digital-0.3", PHYSICS, players, initial, NOW);
    }
}

package br.com.discstrike.match.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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

    @Test
    void anAdvanceIsOneVersionAheadAndContinuesTheEventNumbers() {
        Match match = start(PLAYERS, engine.start(Team.RED)).match();
        MatchState next = engine.timeout(match.state());
        Instant later = NOW.plusSeconds(45);
        Instant deadline = later.plusSeconds(45);
        List<MatchEvent> events = List.of(new MatchEvent.TurnStarted(Team.BLUE, TWO, deadline, 8));

        MatchTransition advanced = match.advance(next, Optional.of(deadline), events, later);

        assertThat(advanced).isEqualTo(new MatchTransition(
                new Match(match.id(), match.roomId(), "digital-0.3", PHYSICS, PLAYERS, Team.RED, next, 1, 4,
                        Optional.of(deadline), NOW),
                events, later));
        assertThat(advanced.firstEventSeq()).isEqualTo(4);
    }

    @Test
    void thereIsADeadlineOnlyWhileSomeoneHasToAct() {
        Match match = start(PLAYERS, engine.start(Team.RED)).match();
        MatchState aiming = match.state();
        MatchState finished = new MatchState(MatchPhase.FINISHED, aiming.round(), aiming.roundWins(),
                aiming.readyTeams(), Optional.of(Team.RED), Optional.empty());

        assertThatThrownBy(() -> match.advance(aiming, Optional.empty(), List.of(), NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> match.advance(finished, Optional.of(NOW), List.of(), NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(match.advance(finished, Optional.empty(), List.of(), NOW).match().deadline()).isEmpty();
    }

    @Test
    void theDeadlineItselfIsAlreadyTooLate() {
        Match match = start(PLAYERS, engine.start(Team.RED)).match();
        MatchDeadline deadline = match.deadline().orElseThrow();

        assertThat(match.isExpired(deadline, NOW.plusSeconds(45).minusNanos(1_000))).isFalse();
        assertThat(match.isExpired(deadline, NOW.plusSeconds(45))).isTrue();
    }

    @Test
    void onlyTheCurrentDeadlineExpires() {
        Match match = start(PLAYERS, engine.start(Team.RED)).match();
        Instant at = NOW.plusSeconds(45);
        Instant muchLater = NOW.plusSeconds(600);

        assertThat(Stream.of(
                new MatchDeadline(new UUID(0, 99), MatchPhase.AIMING, 0, at),
                new MatchDeadline(match.id(), MatchPhase.ROUND_INTERVAL, 0, at),
                new MatchDeadline(match.id(), MatchPhase.AIMING, 1, at),
                new MatchDeadline(match.id(), MatchPhase.AIMING, 0, at.minusSeconds(1))))
                .noneMatch(deadline -> match.isExpired(deadline, muchLater));
    }

    private static MatchTransition start(List<MatchPlayer> players, MatchState initial) {
        return Match.start(new UUID(0, 20), new UUID(0, 10), "digital-0.3", PHYSICS, players, initial, NOW);
    }
}

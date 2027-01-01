package br.com.discstrike.match.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.lobby.application.InvitedRoom;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.Room;
import br.com.discstrike.lobby.domain.RoomMember;
import br.com.discstrike.lobby.domain.RoomName;
import br.com.discstrike.lobby.domain.RoomStatus;
import br.com.discstrike.lobby.domain.RoomVisibility;
import br.com.discstrike.match.application.AttendanceRepository.AbsenceSignal;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchDeadline;
import br.com.discstrike.match.domain.MatchRefusal;
import br.com.discstrike.match.domain.MatchRefusedException;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Deadlines, readiness and departures with a clock moved by the tests. Red always starts and plays on the left, and
 * there is one attempt per team, so that two attempts decide a round. Matches start in a distant past, before the
 * ones of other tests.
 */
@ServerIntegrationTest
class MatchLifecycleIT {

    private static final Instant START = Instant.parse("1999-01-01T12:00:00Z");
    private static final String TO_THE_CENTRE = "68.118";
    private static final String WEAKEST = "3";

    @Autowired
    private MatchCoordinator coordinator;
    @Autowired
    private MatchRepository matches;
    @Autowired
    private ShotRepository shots;
    @Autowired
    private AttendanceRepository attendances;
    @Autowired
    private RoomService rooms;
    @Autowired
    private PlayerService players;
    @Autowired
    private TransactionOperations transaction;
    @Autowired
    private JsonMapper json;
    @Autowired
    private JdbcTemplate jdbc;

    private volatile Instant now = START;
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return now;
        }
    };
    private MatchRules rules = shortRules(2);
    private InvitedRoom invited;
    private Match match;

    // Turn deadline: RULE-08

    @Test
    void anExpiredTurnIsStoredAsATimeoutWithoutADisc() {
        startAMatch();
        now = START.plusSeconds(45);

        expireNow();

        Match next = current();
        assertThat(next.state().round().turn()).isEqualTo(Team.BLUE);
        assertThat(next.state().round().shotsUsed()).isEqualTo(new TeamTally(1, 0));
        assertThat(next.state().round().discs()).isEmpty();
        assertThat(next.deadlineAt()).contains(START.plusSeconds(90));
        assertThat(shotRows()).containsExactly("RED 1 TIMEOUT SETTLED v1 empty");
        assertThat(jdbc.queryForObject("select bool_and(accepted_at = settled_at and settled_at = ?::timestamptz) "
                + "from shot where match_id = ?", Boolean.class, now.toString(), match.id())).isTrue();
        assertThat(jdbc.queryForObject("select count(last_settled_shot_id) from match_checkpoint where match_id = ?",
                Integer.class, match.id())).isZero();
        assertThat(events()).containsExactly("4 1 TURN_EXPIRED", "5 1 TURN_STARTED");
        assertThat(payload("TURN_EXPIRED"))
                .isEqualTo(json.readTree("{\"team\": \"RED\", \"attempt\": 1, \"reason\": \"TIMEOUT\"}"));
    }

    @Test
    void theTurnIsStillOpenRightBeforeItsDeadline() {
        startAMatch();
        now = START.plusSeconds(45).minusNanos(1_000);

        expireNow();

        assertThat(current()).isEqualTo(match);
        assertThat(shotRows()).isEmpty();
    }

    @Test
    void anOldOrRepeatedSignalLosesNoOtherAttempt() {
        startAMatch();
        MatchDeadline first = match.deadline().orElseThrow();
        // Late enough for the next turn to be over too.
        now = START.plusSeconds(45);
        MatchDeadlines deadlines = deadlines();
        assertThat(deadlines.expire(first)).isPresent();
        now = START.plusSeconds(500);

        assertThat(deadlines.expire(first)).isEmpty();

        assertThat(shotRows()).hasSize(1);
        assertThat(current().stateVersion()).isEqualTo(1);
    }

    /** At the deadline the launch is always refused, so only the timeout can take the attempt. */
    @RepeatedTest(5)
    void aLaunchAtTheDeadlineNeverCompetesWithTheTimeout() throws Exception {
        startAMatch();
        now = START.plusSeconds(45);
        MatchDeadline deadline = match.deadline().orElseThrow();

        List<Boolean> done = together(List.of(
                () -> deadlines().expire(deadline).isPresent(),
                () -> deadlines().expire(deadline).isPresent(),
                () -> accepted(() -> launch(Team.RED, WEAKEST, 0))));

        assertThat(done.subList(0, 2)).containsOnlyOnce(true);
        assertThat(done.get(2)).isFalse();
        assertThat(shotRows()).containsExactly("RED 1 TIMEOUT SETTLED v1 empty");
    }

    /** RULE-12: the 45 seconds given after the failure run out like any other. */
    @Test
    void theNewDeadlineAfterAPhysicsFailureIsEnforcedAndTheTimeoutTakesTheAttempt() {
        startAMatch(neverSettles());
        now = START.plusSeconds(30);
        launch(Team.RED, WEAKEST, 0);
        assertThat(current().deadlineAt()).contains(START.plusSeconds(75));

        now = START.plusSeconds(45);
        expireNow();
        assertThat(current().stateVersion()).as("the old deadline is worth nothing").isEqualTo(2);

        now = START.plusSeconds(75);
        expireNow();

        assertThat(shotRows())
                .containsExactly("RED 1 LAUNCH VOIDED v1 filled", "RED 1 TIMEOUT SETTLED v3 empty");
        assertThat(current().state().round().turn()).isEqualTo(Team.BLUE);
        assertThat(current().state().round().retryingShot()).isFalse();

        // The failures are not consecutive, so the match goes on after the one of the opponent.
        launch(Team.BLUE, WEAKEST, 3);
        assertThat(current().state().phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(current().state().round().retryingShot()).isTrue();
    }

    @Test
    void aFailureWhileStoringATimeoutLosesNoAttempt() {
        startAMatch();
        now = START.plusSeconds(45);
        jdbc.update("""
                insert into match_event (id, match_id, event_seq, state_version, event_type, payload)
                values (gen_random_uuid(), ?, 5, 0, 'TURN_STARTED', '{}')""", match.id());

        assertThatThrownBy(() -> deadlines().expire(match.deadline().orElseThrow()))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(current()).isEqualTo(match);
        assertThat(shotRows()).isEmpty();
    }

    // Interval: RULE-07

    @Test
    void theIntervalEndsAfterSixtySecondsAndStartsOneRound() throws Exception {
        startTheInterval();
        Instant intervalEnd = now.plusSeconds(60);
        MatchDeadline deadline = current().deadline().orElseThrow();
        assertThat(deadline.at()).isEqualTo(intervalEnd);
        now = intervalEnd.minusNanos(1_000);
        expireNow();
        assertThat(current().state().phase()).isEqualTo(MatchPhase.ROUND_INTERVAL);

        now = intervalEnd;
        List<Boolean> applied =
                together(Collections.nCopies(6, () -> deadlines().expire(deadline).isPresent()));

        assertThat(applied).containsOnlyOnce(true);
        assertSecondRound(false, false);
        assertThat(events()).endsWith("9 4 ROUND_STARTED", "10 4 TURN_STARTED");
    }

    @Test
    void onlyBothReadyPlayersShortenTheInterval() {
        startTheInterval();
        Instant intervalEnd = now.plusSeconds(60);
        now = now.plusSeconds(10);

        Match oneReady = ready(Team.BLUE, 1);
        Match repeated = ready(Team.BLUE, 1);

        assertThat(oneReady.state().phase()).isEqualTo(MatchPhase.ROUND_INTERVAL);
        assertThat(oneReady.deadlineAt()).contains(intervalEnd);
        assertThat(repeated).isEqualTo(oneReady).isEqualTo(current());
        assertThat(readyColumns(1)).isEqualTo("false true");
        assertThat(payload("ROUND_READY_CHANGED")).isEqualTo(
                json.readTree("{\"roundNumber\": 1, \"roundReady\": {\"RED\": false, \"BLUE\": true}}"));

        Match started = ready(Team.RED, 1);

        assertThat(started).isEqualTo(current());
        assertThat(started.deadlineAt()).contains(now.plusSeconds(45));
        assertSecondRound(true, true);
        assertThat(events()).endsWith(
                "9 4 ROUND_READY_CHANGED", "10 5 ROUND_READY_CHANGED", "11 5 ROUND_STARTED", "12 5 TURN_STARTED");

        // The answer was lost: repeating the request does not touch the new round.
        assertThat(ready(Team.RED, 1)).isEqualTo(started);
        assertRefused(() -> ready(Team.RED, 2), MatchRefusal.MATCH_NOT_IN_INTERVAL);
    }

    @Test
    void oneReadyPlayerDoesNotChangeTheEndOfTheInterval() {
        startTheInterval();
        MatchDeadline beforeReady = current().deadline().orElseThrow();
        ready(Team.RED, 1);
        now = beforeReady.at();

        assertThat(deadlines().expire(beforeReady)).as("signal of the version before the readiness").isEmpty();
        assertRefused(() -> ready(Team.BLUE, 1), MatchRefusal.DEADLINE_EXPIRED);
        expireNow();

        assertSecondRound(true, false);
        assertRefused(() -> ready(Team.BLUE, 1), MatchRefusal.MATCH_NOT_IN_INTERVAL);
    }

    @Test
    void refusesReadinessForAnotherRoundOrOutsideTheInterval() {
        startAMatch();
        assertRefused(() -> ready(Team.RED, 1), MatchRefusal.MATCH_NOT_IN_INTERVAL);
        finishRound();

        Match interval = current();
        assertRefused(() -> ready(Team.RED, 2), MatchRefusal.STALE_MATCH_STATE);
        assertThatThrownBy(() -> readiness().ready(match.id(), UUID.randomUUID(), 1))
                .isInstanceOf(MatchNotFoundException.class);
        assertThat(current()).isEqualTo(interval);
    }

    /** The requests are made one microsecond before the deadline and the signals exactly at it. */
    @RepeatedTest(5)
    void readinessAndTheEndOfTheIntervalStartOneRound() throws Exception {
        startTheInterval();
        MatchDeadline deadline = current().deadline().orElseThrow();
        Clock onTime = Clock.fixed(deadline.at().minusNanos(1_000), ZoneOffset.UTC);
        RoundReadyService readiness = new RoundReadyService(coordinator, matches, attendances, rules, onTime);
        now = deadline.at();

        together(List.of(
                () -> accepted(() -> readiness.ready(match.id(), match.playerOf(Team.RED), 1)),
                () -> accepted(() -> readiness.ready(match.id(), match.playerOf(Team.BLUE), 1)),
                () -> accepted(() -> readiness.ready(match.id(), match.playerOf(Team.BLUE), 1)),
                () -> deadlines().expire(deadline).isPresent()));
        expireNow();

        assertThat(jdbc.queryForObject("select count(*) from round where match_id = ?", Integer.class, match.id()))
                .isEqualTo(2);
        assertThat(events()).filteredOn(event -> event.endsWith("ROUND_STARTED")).hasSize(1);
        assertThat(current().state().round().shotsUsed()).isEqualTo(TeamTally.ZERO);
    }

    // Resignation

    @Test
    void aResignationEndsTheMatchOnceAndReopensTheRoom() {
        startAMatch();
        now = START.plusSeconds(5);

        Match ended = attendance().resign(match.id(), match.playerOf(Team.RED));

        assertThat(ended).isEqualTo(current());
        assertThat(matchRow()).isEqualTo("ABANDONED RESIGNED winner BLUE");
        assertThat(roundRow(1)).isEqualTo("ABANDONED 0-0 winner none");
        assertThat(events()).containsExactly("4 1 MATCH_FINISHED");
        assertThat(payload("MATCH_FINISHED")).isEqualTo(json.readTree("""
                {"winnerTeam": "BLUE", "endReason": "RESIGNED", "roundWins": {"RED": 0, "BLUE": 0}}"""));
        assertRoomReopened();

        assertThat(attendance().resign(match.id(), match.playerOf(Team.RED))).isEqualTo(ended);
        assertThat(attendance().resign(match.id(), match.playerOf(Team.BLUE))).isEqualTo(ended);
        assertThat(attendance().disconnected(match.id(), match.playerOf(Team.BLUE))).isEmpty();
        assertThat(attendance().applyAbsences(match.id())).isEmpty();
        assertThat(events()).hasSize(1);
        assertThatThrownBy(() -> attendance().resign(match.id(), UUID.randomUUID()))
                .isInstanceOf(MatchNotFoundException.class);
    }

    @Test
    void aResignationInTheIntervalKeepsTheFinishedRound() {
        startTheInterval();

        attendance().resign(match.id(), match.playerOf(Team.RED));

        assertThat(matchRow()).isEqualTo("ABANDONED RESIGNED winner BLUE");
        assertThat(roundRow(1)).isEqualTo("FINISHED 5-0 winner RED");
        assertThat(payload("MATCH_FINISHED").get("roundWins").get("RED").asInt()).isEqualTo(1);
    }

    @RepeatedTest(5)
    void simultaneousResignationsHaveOneEffect() throws Exception {
        startAMatch();

        together(List.of(
                () -> attendance().resign(match.id(), match.playerOf(Team.RED)),
                () -> attendance().resign(match.id(), match.playerOf(Team.RED)),
                () -> attendance().resign(match.id(), match.playerOf(Team.BLUE)),
                () -> attendance().resign(match.id(), match.playerOf(Team.BLUE))));

        assertThat(events()).containsExactly("4 1 MATCH_FINISHED");
        assertRoomReopened();
    }

    @Test
    void aResignationDuringAShotIsStoredAndAppliedWithTheResult() {
        startAMatch();
        List<Runnable> simulation = new ArrayList<>();
        launchLater(Team.RED, TO_THE_CENTRE, simulation);
        Match simulating = current();

        Match answer = attendance().resign(match.id(), match.playerOf(Team.RED));
        attendance().resign(match.id(), match.playerOf(Team.RED));
        attendance().resign(match.id(), match.playerOf(Team.BLUE));

        assertThat(answer).isEqualTo(simulating).isEqualTo(current());
        assertThat(jdbc.queryForList("select team from match_player where match_id = ? and resigned_at is not null",
                String.class, match.id())).containsExactly("RED");
        assertThat(rooms.get(match.roomId(), match.playerOf(Team.RED)).status()).isEqualTo(RoomStatus.IN_MATCH);

        simulation.getFirst().run();

        assertThat(matchRow()).isEqualTo("ABANDONED RESIGNED winner BLUE");
        assertThat(roundRow(1)).isEqualTo("ABANDONED 5-0 winner none");
        assertThat(shotRows()).containsExactly("RED 1 LAUNCH SETTLED v1 filled");
        assertThat(events()).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 MATCH_FINISHED");
        assertRoomReopened();
    }

    @Test
    void aResignationDuringTheShotThatEndsTheRoundKeepsTheRound() {
        startAMatch();
        launch(Team.RED, TO_THE_CENTRE, 0);
        List<Runnable> simulation = new ArrayList<>();
        launchLater(Team.BLUE, WEAKEST, simulation);
        attendance().resign(match.id(), match.playerOf(Team.RED));

        simulation.getFirst().run();

        assertThat(matchRow()).isEqualTo("ABANDONED RESIGNED winner BLUE");
        assertThat(roundRow(1)).isEqualTo("FINISHED 5-0 winner RED");
        assertThat(events()).endsWith("8 4 SHOT_SETTLED", "9 4 ROUND_FINISHED", "10 4 MATCH_FINISHED");
        assertThat(payload("ROUND_FINISHED").get("intervalEndsAt").isNull()).isTrue();
    }

    @Test
    void theShotThatEndsTheMatchPrevailsOverAResignation() {
        rules = shortRules(1);
        startAMatch();
        launch(Team.RED, TO_THE_CENTRE, 0);
        List<Runnable> simulation = new ArrayList<>();
        launchLater(Team.BLUE, WEAKEST, simulation);
        attendance().resign(match.id(), match.playerOf(Team.RED));

        simulation.getFirst().run();

        assertThat(matchRow()).isEqualTo("FINISHED ROUNDS_WON winner RED");
        assertRoomReopened();
    }

    /** The resignation would not end the match by itself: only the second failure in a row does. */
    @Test
    void theFirstPhysicsFailureDoesNotCancelAResignationAndTheSecondPrevails() {
        startAMatch(neverSettles());
        List<Runnable> simulation = new ArrayList<>();
        launchLater(Team.RED, WEAKEST, simulation);
        attendance().resign(match.id(), match.playerOf(Team.RED));
        simulation.removeFirst().run();
        assertThat(matchRow()).isEqualTo("ABANDONED RESIGNED winner BLUE");
        assertThat(events()).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_VOIDED", "6 2 MATCH_FINISHED");

        startAMatch(neverSettles());
        launch(Team.RED, WEAKEST, 0);
        launchLater(Team.RED, WEAKEST, simulation);
        attendance().resign(match.id(), match.playerOf(Team.RED));
        simulation.removeFirst().run();
        assertThat(matchRow()).isEqualTo("ABANDONED PHYSICS_FAILURE winner none");
    }

    // Disconnection: RULE-10 and RULE-11

    @Test
    void theClockGoesOnWhileAPlayerIsAwayAndComingBackInTimeChangesNothing() {
        startAMatch();
        assertThat(attendance().disconnected(match.id(), match.playerOf(Team.RED)))
                .contains(START.plusSeconds(60));
        now = START.plusSeconds(10);
        assertThat(attendance().disconnected(match.id(), match.playerOf(Team.RED)))
                .as("a repeated signal does not restart the tolerance").contains(START.plusSeconds(60));
        assertThat(current()).isEqualTo(match);

        now = START.plusSeconds(45);
        expireNow();
        assertThat(current().state().round().turn()).isEqualTo(Team.BLUE);

        now = START.plusSeconds(60).minusNanos(1_000);
        absences().dispatchDue();
        attendance().reconnected(match.id(), match.playerOf(Team.RED));
        now = START.plusSeconds(80);
        absences().dispatchDue();

        assertThat(current().state().phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(attendances.find(match.id()).disconnectedAt()).isEmpty();
    }

    @RepeatedTest(3)
    void aPlayerWhoDoesNotComeBackLosesOnce() throws Exception {
        startAMatch();
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = START.plusSeconds(30);
        launch(Team.RED, WEAKEST, 0);
        now = START.plusSeconds(60);

        together(Collections.nCopies(4, () -> {
            absences().dispatchDue();
            return true;
        }));
        attendance().reconnected(match.id(), match.playerOf(Team.RED));

        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
        assertThat(events()).containsExactly(
                "4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 TURN_STARTED", "7 3 MATCH_FINISHED");
        assertRoomReopened();
    }

    @Test
    void theOpponentWhoComesBackInTimeWinsAtOnce() {
        startAMatch();
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = START.plusSeconds(40);
        attendance().disconnected(match.id(), match.playerOf(Team.BLUE));
        now = START.plusSeconds(60);
        absences().dispatchDue();
        assertThat(matchRow()).as("waits for the tolerance of blue").startsWith("AIMING");

        now = START.plusSeconds(70);
        assertThat(attendance().reconnected(match.id(), match.playerOf(Team.RED)).isOver())
                .as("red is late").isFalse();
        now = START.plusSeconds(99);
        Match ended = attendance().reconnected(match.id(), match.playerOf(Team.BLUE));

        assertThat(ended).isEqualTo(current());
        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
    }

    @Test
    void withoutBothPlayersTheMatchEndsWithoutAWinner() {
        startAMatch();
        attendance().disconnected(match.id(), match.playerOf(Team.BLUE));
        now = START.plusSeconds(40);
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = START.plusSeconds(100).minusNanos(1_000);
        absences().dispatchDue();
        assertThat(matchRow()).startsWith("AIMING");

        now = START.plusSeconds(100);
        absences().dispatchDue();

        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner none");
        assertThat(payload("MATCH_FINISHED").get("winnerTeam").isNull()).isTrue();
        assertRoomReopened();
    }

    /** Coming back late, still during the simulation, does not undo the absence. */
    @Test
    void anAbsenceIsOnlyDecidedAfterTheShotInProgress() {
        startAMatch();
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        List<Runnable> simulation = new ArrayList<>();
        launchLater(Team.RED, TO_THE_CENTRE, simulation);
        Match simulating = current();
        now = START.plusSeconds(61);

        absences().dispatchDue();
        assertThat(attendance().applyAbsences(match.id())).isEmpty();
        attendance().reconnected(match.id(), match.playerOf(Team.RED));
        assertThat(current()).isEqualTo(simulating);

        simulation.getFirst().run();

        assertThat(shotRows()).containsExactly("RED 1 LAUNCH SETTLED v1 filled");
        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
        assertThat(events()).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 MATCH_FINISHED");
    }

    /** The shot of blue would end the match with the victory of red, who is already out. */
    @Test
    void aMatchDecidedByAnAbsenceTakesNoNewLaunchBeforeItIsEnded() {
        rules = shortRules(1);
        startAMatch();
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = START.plusSeconds(30);
        LaunchRequest accepted = request(Team.RED, TO_THE_CENTRE, 0);
        ShotReceipt first = shotService().launch(match.id(), match.playerOf(Team.RED), accepted);
        Match blueTurn = current();
        List<String> events = events();
        now = START.plusSeconds(60);

        assertRefused(() -> launch(Team.BLUE, WEAKEST, 2), MatchRefusal.MATCH_NOT_AIMING);
        ShotReceipt repeated = shotService().launch(match.id(), match.playerOf(Team.RED), accepted);

        assertThat(repeated.repeated()).isTrue();
        assertThat(repeated.shotId()).isEqualTo(first.shotId());
        assertThat(current()).isEqualTo(blueTurn);
        assertThat(shotRows()).containsExactly("RED 1 LAUNCH SETTLED v1 filled");
        assertThat(events()).isEqualTo(events);

        absences().dispatchDue();
        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
    }

    @Test
    void aLaunchIsStillAcceptedWhileTheAbsenceIsNotDecided() {
        startAMatch();
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = START.plusSeconds(30);
        launch(Team.RED, WEAKEST, 0);
        now = START.plusSeconds(60).minusNanos(1_000);

        launch(Team.BLUE, WEAKEST, 2);

        assertThat(shotRows()).hasSize(2);

        // Both away: at 60 seconds red is out, but blue still has its own tolerance.
        startAMatch();
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = START.plusSeconds(30);
        launch(Team.RED, WEAKEST, 0);
        attendance().disconnected(match.id(), match.playerOf(Team.BLUE));
        now = START.plusSeconds(60);

        launch(Team.BLUE, WEAKEST, 2);

        assertThat(shotRows()).hasSize(2);
    }

    @Test
    void aMatchDecidedByAnAbsenceTakesNoNewReadinessBeforeItIsEnded() {
        startAMatch();
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        finishRound();
        now = START.plusSeconds(60).minusNanos(1_000);
        Match blueReady = ready(Team.BLUE, 1);
        List<String> events = events();
        now = START.plusSeconds(60);

        assertRefused(() -> ready(Team.RED, 1), MatchRefusal.MATCH_NOT_IN_INTERVAL);
        assertThat(ready(Team.BLUE, 1)).as("already accepted").isEqualTo(blueReady);

        assertThat(current()).isEqualTo(blueReady);
        assertThat(readyColumns(1)).isEqualTo("false true");
        assertThat(jdbc.queryForObject("select count(*) from round where match_id = ?", Integer.class, match.id()))
                .isEqualTo(1);
        assertThat(events()).isEqualTo(events);

        absences().dispatchDue();
        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
        assertThat(roundRow(1)).isEqualTo("FINISHED 5-0 winner RED");
    }

    // Absence and deadline both over (ADR 024). The turn is of blue, whose timeout ends the round won by red.

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aTurnThatEndedBeforeTheAbsenceIsLostAndThenTheMatchEnds(boolean absenceSignalFirst) {
        startWithBlueTurnEndingAt(START.plusSeconds(60).minusNanos(1_000));
        now = START.plusSeconds(65);

        applySignals(absenceSignalFirst);

        assertThat(shotRows()).containsExactly("RED 1 LAUNCH SETTLED v1 filled", "BLUE 1 TIMEOUT SETTLED v3 empty");
        assertThat(roundRow(1)).isEqualTo("FINISHED 5-0 winner RED");
        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
        assertThat(events()).endsWith(
                "6 2 TURN_STARTED", "7 3 TURN_EXPIRED", "8 3 ROUND_FINISHED", "9 4 MATCH_FINISHED");
        assertRoomReopened();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aTurnThatEndedTheMatchBeforeTheAbsencePrevails(boolean absenceSignalFirst) {
        rules = shortRules(1);
        startWithBlueTurnEndingAt(START.plusSeconds(60).minusNanos(1_000));
        now = START.plusSeconds(65);

        applySignals(absenceSignalFirst);

        assertThat(matchRow()).isEqualTo("FINISHED ROUNDS_WON winner RED");
        assertThat(events()).endsWith("7 3 TURN_EXPIRED", "8 3 ROUND_FINISHED", "9 3 MATCH_FINISHED");
        assertRoomReopened();
    }

    /** The timeout would give the match to red, who is out. */
    @ParameterizedTest
    @CsvSource({"0, true", "0, false", "1, true", "1, false"})
    void anAbsenceBeforeOrAtTheEndOfTheTurnPrevails(long microsLater, boolean absenceSignalFirst) {
        rules = shortRules(1);
        startWithBlueTurnEndingAt(START.plusSeconds(60).plusNanos(microsLater * 1_000));
        now = START.plusSeconds(65);

        applySignals(absenceSignalFirst);

        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
        assertThat(shotRows()).containsExactly("RED 1 LAUNCH SETTLED v1 filled");
        assertThat(events()).endsWith("6 2 TURN_STARTED", "7 3 MATCH_FINISHED");
        assertRoomReopened();
    }

    /** The first signal may run at the very instant both are over. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anAbsencePrevailsInTheExactInstantOfBoth(boolean absenceSignalFirst) {
        startWithBlueTurnEndingAt(START.plusSeconds(60));
        now = START.plusSeconds(60);

        applySignals(absenceSignalFirst);

        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
        assertThat(shotRows()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anIntervalThatEndedBeforeTheAbsenceStartsOneRoundAndThenTheMatchEnds(boolean absenceSignalFirst) {
        startTheInterval();
        now = now.plusNanos(1_000);
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = now.plusSeconds(65);

        applySignals(absenceSignalFirst);

        assertThat(roundRow(2)).isEqualTo("ABANDONED 0-0 winner none");
        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
        assertThat(events()).endsWith("9 4 ROUND_STARTED", "10 4 TURN_STARTED", "11 5 MATCH_FINISHED");
        assertThat(events()).filteredOn(event -> event.endsWith("ROUND_STARTED")).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"0, true", "0, false", "1, true", "1, false"})
    void anAbsenceBeforeOrAtTheEndOfTheIntervalStartsNoRound(long microsLater, boolean absenceSignalFirst) {
        startTheInterval();
        Instant intervalStart = now;
        now = intervalStart.minusNanos(microsLater * 1_000);
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = intervalStart.plusSeconds(65);

        applySignals(absenceSignalFirst);

        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
        assertThat(roundRow(1)).isEqualTo("FINISHED 5-0 winner RED");
        assertThat(events()).noneMatch(event -> event.endsWith("ROUND_STARTED"));
        assertThat(events()).endsWith("9 4 MATCH_FINISHED");
    }

    /** Red is out at 60 s, but until the end of the tolerance of blue the clock still counts. */
    @ParameterizedTest
    @CsvSource({
        "89, true, FINISHED ROUNDS_WON winner RED", "89, false, FINISHED ROUNDS_WON winner RED",
        "90, true, ABANDONED DISCONNECTED winner none", "90, false, ABANDONED DISCONNECTED winner none"})
    void withBothAwayOnlyTheConclusiveInstantIsCompared(int turnEnd, boolean absenceSignalFirst, String result) {
        rules = shortRules(1);
        startAMatch();
        launch(Team.RED, TO_THE_CENTRE, 0);
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = START.plusSeconds(30);
        attendance().disconnected(match.id(), match.playerOf(Team.BLUE));
        moveDeadlineTo(START.plusSeconds(turnEnd));
        now = START.plusSeconds(95);

        applySignals(absenceSignalFirst);

        assertThat(matchRow()).isEqualTo(result);
    }

    /** Blue only wins when it comes back, at 80 s. Until then the absence of red, out at 60 s, decided nothing. */
    @ParameterizedTest
    @CsvSource({
        "1, 79, FINISHED ROUNDS_WON winner RED", "2, 79, ABANDONED DISCONNECTED winner BLUE",
        "1, 80, ABANDONED DISCONNECTED winner BLUE"})
    void theReturnThatDecidesTheMatchComesAfterAnEarlierDeadline(int roundsToWin, int turnEnd, String result) {
        rules = shortRules(roundsToWin);
        startAMatch();
        launch(Team.RED, TO_THE_CENTRE, 0);
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = START.plusSeconds(30);
        attendance().disconnected(match.id(), match.playerOf(Team.BLUE));
        moveDeadlineTo(START.plusSeconds(turnEnd));
        now = START.plusSeconds(80);

        Match ended = attendance().reconnected(match.id(), match.playerOf(Team.BLUE));

        assertThat(ended).isEqualTo(current());
        assertThat(matchRow()).isEqualTo(result);
        assertThat(shotRows()).hasSize(turnEnd < 80 ? 2 : 1);
    }

    /** The absence came before the resignation, and the end of the turn before both. */
    @Test
    void aResignationAfterBothAppliesThemInOrderAndAnswersWithTheEnd() {
        startWithBlueTurnEndingAt(START.plusSeconds(59));
        now = START.plusSeconds(65);

        Match ended = attendance().resign(match.id(), match.playerOf(Team.BLUE));

        assertThat(ended).isEqualTo(current());
        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
        assertThat(events()).endsWith("7 3 TURN_EXPIRED", "8 3 ROUND_FINISHED", "9 4 MATCH_FINISHED");
    }

    /** At 70 s red is out, but blue is still in its tolerance, so no absence was decided when it gave up. */
    @ParameterizedTest
    @ValueSource(ints = {80, 95})
    void aResignationDuringAShotPrevailsOverAnAbsenceDecidedByALaterReturn(int settledAt) {
        startAMatch();
        List<Runnable> simulation = launchWithBothAway(Team.RED, TO_THE_CENTRE);
        now = START.plusSeconds(70);
        assertThat(attendance().resign(match.id(), match.playerOf(Team.BLUE)).isOver()).isFalse();
        now = START.plusSeconds(80);
        assertThat(attendance().reconnected(match.id(), match.playerOf(Team.BLUE)).isOver()).isFalse();
        now = START.plusSeconds(settledAt);

        simulation.getFirst().run();

        assertThat(matchRow()).isEqualTo("ABANDONED RESIGNED winner RED");
        assertThat(shotRows()).containsExactly("RED 1 LAUNCH SETTLED v1 filled");
        assertThat(events()).containsExactly("4 1 SHOT_STARTED", "5 2 SHOT_SETTLED", "6 2 MATCH_FINISHED");
        assertRoomReopened();
    }

    @Test
    void anAbsenceDecidedByAReturnPrevailsOverALaterResignation() {
        startAMatch();
        List<Runnable> simulation = launchWithBothAway(Team.RED, TO_THE_CENTRE);
        now = START.plusSeconds(65);
        attendance().reconnected(match.id(), match.playerOf(Team.BLUE));
        now = START.plusSeconds(70);
        attendance().resign(match.id(), match.playerOf(Team.BLUE));

        simulation.getFirst().run();

        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
    }

    @Test
    void theShotThatEndsTheMatchPrevailsOverAResignationFollowedByAReturn() {
        rules = shortRules(1);
        startAMatch();
        launch(Team.RED, TO_THE_CENTRE, 0);
        List<Runnable> simulation = launchWithBothAway(Team.BLUE, WEAKEST);
        now = START.plusSeconds(70);
        attendance().resign(match.id(), match.playerOf(Team.RED));
        now = START.plusSeconds(80);
        attendance().reconnected(match.id(), match.playerOf(Team.BLUE));

        simulation.getFirst().run();

        assertThat(matchRow()).isEqualTo("FINISHED ROUNDS_WON winner RED");
    }

    @Test
    void aResignationIsNotDelayedByAnExpiredTurn() {
        startAMatch();
        now = START.plusSeconds(50);

        attendance().resign(match.id(), match.playerOf(Team.RED));

        assertThat(matchRow()).isEqualTo("ABANDONED RESIGNED winner BLUE");
        assertThat(shotRows()).isEmpty();
    }

    @RepeatedTest(5)
    void simultaneousSignalsApplyTheDeadlineAndTheAbsenceOnce() throws Exception {
        startWithBlueTurnEndingAt(START.plusSeconds(59));
        now = START.plusSeconds(65);
        MatchDeadline deadline = current().deadline().orElseThrow();

        together(List.of(
                () -> deadlines().expire(deadline),
                () -> attendance().applyAbsences(match.id()),
                () -> deadlines().expire(deadline),
                () -> attendance().applyAbsences(match.id())));

        assertThat(matchRow()).isEqualTo("ABANDONED DISCONNECTED winner BLUE");
        assertThat(events()).endsWith(
                "6 2 TURN_STARTED", "7 3 TURN_EXPIRED", "8 3 ROUND_FINISHED", "9 4 MATCH_FINISHED");
    }

    @Test
    void anotherPlayerCannotChangeTheAttendance() {
        startAMatch();
        UUID stranger = UUID.randomUUID();

        assertThatThrownBy(() -> attendance().disconnected(match.id(), stranger))
                .isInstanceOf(MatchNotFoundException.class);
        assertThatThrownBy(() -> attendance().reconnected(match.id(), stranger))
                .isInstanceOf(MatchNotFoundException.class);
    }

    @Test
    void pagesOfAbsencesNeitherSkipNorRepeat() {
        for (int i = 0; i < 3; i++) {
            startAMatch();
            attendance().disconnected(match.id(), match.playerOf(Team.RED));
            attendance().disconnected(match.id(), match.playerOf(Team.BLUE));
        }

        List<AbsenceSignal> all = attendances.findAbsences(START, Optional.empty(), 1_000);
        List<AbsenceSignal> paged = new ArrayList<>();
        List<AbsenceSignal> page = attendances.findAbsences(START, Optional.empty(), 2);
        while (!page.isEmpty()) {
            paged.addAll(page);
            page = attendances.findAbsences(START, Optional.of(page.getLast()), 2);
        }

        assertThat(all).hasSizeGreaterThanOrEqualTo(3).contains(new AbsenceSignal(match.id(), START));
        assertThat(paged).isEqualTo(all).doesNotHaveDuplicates();
        assertThat(attendances.findAbsences(START.minusNanos(1_000), Optional.empty(), 1_000)).isEmpty();
    }

    // Room after the match

    @Test
    void theSamePlayersCanPlayAgainInTheReopenedRoom() {
        startAMatch();
        attendance().resign(match.id(), match.playerOf(Team.RED));
        UUID owner = match.playerOf(Team.RED);
        rooms.setReady(match.roomId(), owner, true);
        rooms.setReady(match.roomId(), match.playerOf(Team.BLUE), true);

        Match rematch = transaction.execute(_ -> starting(PhysicsConfig.java1()).start(match.roomId(), owner));

        assertThat(rematch.id()).isNotEqualTo(match.id());
        assertThat(rooms.get(match.roomId(), owner).status()).isEqualTo(RoomStatus.IN_MATCH);
    }

    @Test
    void aRoomThatCannotReopenUndoesTheEndOfTheMatch() {
        startAMatch();
        jdbc.update("update room set status = 'OPEN' where id = ?", match.roomId());

        assertThatThrownBy(() -> attendance().resign(match.id(), match.playerOf(Team.RED)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(current()).isEqualTo(match);
        assertThat(attendances.find(match.id()).resignedAt()).isEmpty();
    }

    private void assertSecondRound(boolean redReady, boolean blueReady) {
        Match second = current();
        assertThat(second.state().phase()).isEqualTo(MatchPhase.AIMING);
        assertThat(second.state().round().number()).isEqualTo(2);
        assertThat(second.state().round().redSide()).isEqualTo(Side.RIGHT);
        assertThat(second.state().round().turn()).isEqualTo(Team.BLUE);
        assertThat(second.state().roundWins()).isEqualTo(new TeamTally(1, 0));
        assertThat(roundRow(1)).isEqualTo("FINISHED 5-0 winner RED");
        assertThat(roundRow(2)).isEqualTo("IN_PROGRESS 0-0 winner none");
        assertThat(jdbc.queryForObject("""
                select concat_ws(' ', starter_team, red_side, regular_limit, started_at = ?::timestamptz)
                from round where match_id = ? and number = 2""", String.class, now.toString(), match.id()))
                .isEqualTo("BLUE RIGHT 1 t");
        assertThat(readyColumns(1)).isEqualTo(redReady + " " + blueReady);
        assertThat(readyColumns(2)).isEqualTo("false false");
    }

    /** Same players, owner and invite, which keeps its validity; nobody is ready. */
    private void assertRoomReopened() {
        Room room = rooms.get(match.roomId(), match.playerOf(Team.RED));
        assertThat(room.status()).isEqualTo(RoomStatus.OPEN);
        assertThat(room.ownerId()).isEqualTo(invited.room().ownerId());
        assertThat(room.invite()).isPresent().isEqualTo(invited.room().invite());
        assertThat(room.members()).extracting(RoomMember::playerId)
                .containsExactly(match.playerOf(Team.RED), match.playerOf(Team.BLUE));
        assertThat(room.members()).noneMatch(RoomMember::ready);
    }

    private static void assertRefused(Runnable action, MatchRefusal expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(MatchRefusedException.class,
                refused -> assertThat(refused.refusal()).isEqualTo(expected));
    }

    private void startAMatch() {
        startAMatch(PhysicsConfig.java1());
    }

    private void startAMatch(PhysicsConfig physics) {
        now = START;
        UUID red = newPlayer();
        UUID blue = newPlayer();
        invited = rooms.create(red, new RoomName("Sala"), RoomVisibility.PRIVATE);
        UUID room = invited.room().id();
        rooms.join(room, blue, invited.inviteCode());
        rooms.setReady(room, red, true);
        rooms.setReady(room, blue, true);
        match = transaction.execute(_ -> starting(physics).start(room, red));
    }

    private MatchService starting(PhysicsConfig physics) {
        return new MatchService(
                rooms, matches, new MatchEngine(physics, rules), rules, physics, () -> Team.RED, clock);
    }

    private void startTheInterval() {
        startAMatch();
        finishRound();
    }

    /** Red scores and blue runs out of time. */
    private void finishRound() {
        launch(Team.RED, TO_THE_CENTRE, 0);
        now = now.plusSeconds(45);
        expireNow();
        assertThat(current().state().phase()).isEqualTo(MatchPhase.ROUND_INTERVAL);
    }

    /** Red leaves at the start, so it is out after 60 seconds, and scores in its only attempt. */
    private void startWithBlueTurnEndingAt(Instant turnEnd) {
        startAMatch();
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        now = turnEnd.minus(Match.TURN_TIME);
        launch(Team.RED, TO_THE_CENTRE, 0);
        assertThat(current().deadlineAt()).contains(turnEnd);
    }

    /** Red leaves at the start and blue after 30 seconds, with the shot still being simulated. */
    private List<Runnable> launchWithBothAway(Team team, String power) {
        attendance().disconnected(match.id(), match.playerOf(Team.RED));
        List<Runnable> simulation = new ArrayList<>();
        launchLater(team, power, simulation);
        now = START.plusSeconds(30);
        attendance().disconnected(match.id(), match.playerOf(Team.BLUE));
        return simulation;
    }

    private void moveDeadlineTo(Instant deadline) {
        jdbc.update("update match set deadline_at = ?::timestamptz where id = ?", deadline.toString(), match.id());
    }

    /** Both searches found the match before any of them acted. Repeating the signals has no effect. */
    private void applySignals(boolean absenceFirst) {
        MatchDeadline deadline = current().deadline().orElseThrow();
        Runnable expire = () -> deadlines().expire(deadline);
        Runnable applyAbsences = () -> attendance().applyAbsences(match.id());
        List<Runnable> signals = absenceFirst ? List.of(applyAbsences, expire) : List.of(expire, applyAbsences);
        signals.forEach(Runnable::run);
        Match ended = current();
        signals.forEach(Runnable::run);
        assertThat(current()).isEqualTo(ended);
    }

    private Match ready(Team team, int round) {
        return readiness().ready(match.id(), match.playerOf(team), round);
    }

    private RoundReadyService readiness() {
        return new RoundReadyService(coordinator, matches, attendances, rules, clock);
    }

    private AttendanceService attendance() {
        return new AttendanceService(coordinator, attendances, policy(), clock, _ -> { });
    }

    private MatchDeadlines deadlines() {
        return new MatchDeadlines(matches, coordinator, policy(), clock, Runnable::run);
    }

    private DeadlinePolicy policy() {
        return new DeadlinePolicy(shots, attendances, rules);
    }

    /** Looks only at this match; the other ones of this class may use other rules. */
    private void expireNow() {
        current().deadline().ifPresent(deadlines()::expire);
    }

    private MatchAbsences absences() {
        return new MatchAbsences(attendances, attendance(), clock, Runnable::run);
    }

    private ShotReceipt launch(Team team, String power, long version) {
        return launch(team, power, version, new ShotRunner(coordinator, shots, attendances, rules, clock,
                ShotPlayback.IMMEDIATE,
                Runnable::run));
    }

    /** The simulation only runs when the test asks. */
    private void launchLater(Team team, String power, List<Runnable> simulation) {
        launch(team, power, current().stateVersion(),
                new ShotRunner(coordinator, shots, attendances, rules, clock, ShotPlayback.IMMEDIATE,
                        simulation::add));
    }

    private ShotReceipt launch(Team team, String power, long version, ShotRunner runner) {
        return new ShotService(coordinator, shots, attendances, runner, rules, clock)
                .launch(match.id(), match.playerOf(team), request(team, power, version));
    }

    private ShotService shotService() {
        return new ShotService(coordinator, shots, attendances,
                new ShotRunner(coordinator, shots, attendances, rules, clock, ShotPlayback.IMMEDIATE,
                        Runnable::run), rules, clock);
    }

    private static LaunchRequest request(Team team, String power, long version) {
        return new LaunchRequest(UUID.randomUUID(), version, new BigDecimal(team == Team.RED ? "125" : "2415"),
                new BigDecimal("635"), BigDecimal.ZERO, new BigDecimal(power), BigDecimal.ZERO);
    }

    private static boolean accepted(Runnable command) {
        try {
            command.run();
            return true;
        } catch (MatchRefusedException refused) {
            return false;
        }
    }

    private Match current() {
        return matches.findById(match.id()).orElseThrow();
    }

    private String matchRow() {
        return jdbc.queryForObject("""
                select concat_ws(' ', status, coalesce(end_reason, 'none'), 'winner', coalesce(winner_team, 'none'))
                from match where id = ?""", String.class, match.id());
    }

    private String roundRow(int number) {
        return jdbc.queryForObject("""
                select concat(status, ' ', red_score, '-', blue_score, ' winner ', coalesce(winner_team, 'none'))
                from round where match_id = ? and number = ?""", String.class, match.id(), number);
    }

    private String readyColumns(int number) {
        return jdbc.queryForObject("""
                select red_next_ready::text || ' ' || blue_next_ready::text
                from round where match_id = ? and number = ?""", String.class, match.id(), number);
    }

    private List<String> shotRows() {
        return jdbc.queryForList("""
                select concat_ws(' ', team, team_attempt, kind, status, 'v' || accepted_state_version,
                    case when num_nonnulls(command_id, x_mm, power_pct) = 0 then 'empty' else 'filled' end)
                from shot where match_id = ? order by accepted_state_version""", String.class, match.id());
    }

    /** Without the three events of the start. */
    private List<String> events() {
        return jdbc.queryForList("""
                select event_seq || ' ' || state_version || ' ' || event_type from match_event
                where match_id = ? and event_seq > 3 order by event_seq""", String.class, match.id());
    }

    private JsonNode payload(String type) {
        return json.readTree(jdbc.queryForObject("""
                select payload::text from match_event where match_id = ? and event_type = ?
                order by event_seq desc limit 1""", String.class, match.id(), type));
    }

    private UUID newPlayer() {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), "Ana").id();
    }

    /** Runs all actions at the same instant and fails if any of them fails. */
    private static <T> List<T> together(List<Callable<T>> actions) throws Exception {
        CountDownLatch ready = new CountDownLatch(actions.size());
        List<T> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(actions.size())) {
            List<Future<T>> pending = new ArrayList<>();
            for (Callable<T> action : actions) {
                pending.add(executor.submit(() -> {
                    ready.countDown();
                    ready.await();
                    return action.call();
                }));
            }
            for (Future<T> result : pending) {
                results.add(result.get());
            }
        }
        return results;
    }

    private static MatchRules shortRules(int roundsToWin) {
        MatchRules official = MatchRules.digital03();
        return new MatchRules("test", official.table(), official.launchLimits(), 1, roundsToWin);
    }

    private static PhysicsConfig neverSettles() {
        PhysicsConfig official = PhysicsConfig.java1();
        return new PhysicsConfig("test", official.ticksPerSecond(), official.solverPasses(),
                official.linearDeceleration(), official.angularDeceleration(), official.wallRestitution(),
                official.discRestitution(), official.contactFriction(), official.maxLaunchSpeed(),
                official.restSpeed(), official.restSpin(), official.settleTicks(), 5);
    }
}

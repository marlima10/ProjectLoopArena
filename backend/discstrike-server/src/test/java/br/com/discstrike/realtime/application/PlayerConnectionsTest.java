package br.com.discstrike.realtime.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.match.application.AttendanceService;
import br.com.discstrike.match.application.MatchQueryService;
import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.TaskScheduler;

/** Order, races and failures that a real socket cannot produce on demand. WebSocketIT covers the rest. */
class PlayerConnectionsTest {

    private static final Instant START = Instant.parse("2027-01-01T12:00:00Z");
    private static final UUID PLAYER = new UUID(1, 1);
    private static final UUID MATCH = new UUID(2, 1);
    private static final UUID OTHER_MATCH = new UUID(2, 2);
    private static final String EVENTS = "/topic/matches/" + MATCH + "/events";
    private static final String FRAMES = "/topic/matches/" + MATCH + "/frames";

    private final RoomService rooms = mock();
    private final MatchQueryService matches = mock();
    private final AttendanceService attendance = mock();
    private final TaskScheduler scheduler = mock();
    /** What the match was told, in order. */
    private final List<String> reports = Collections.synchronizedList(new ArrayList<>());
    private final List<Runnable> retries = new ArrayList<>();
    private Instant now = START;
    private boolean failing;
    private MatchPresence presence;
    private PlayerConnections connections;

    @BeforeEach
    void connectToTheMatch() {
        Clock clock = Clock.fixed(START, ZoneOffset.UTC);
        InstantSource moving = () -> now;
        when(matches.isParticipant(any(), any())).thenReturn(true);
        when(attendance.reconnected(any(), any())).then(_ -> report("back"));
        when(attendance.disconnected(any(), any())).then(_ -> report("away"));
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).then(call -> {
            assertThat(call.<Instant>getArgument(1)).isEqualTo(START.plusSeconds(5));
            retries.add(call.getArgument(0));
            return null;
        });
        presence = new MatchPresence(attendance, scheduler, clock);
        connections = new PlayerConnections(
                rooms, matches, presence, new ConnectionLimits(3, 3, 5), moving.withZone(ZoneOffset.UTC));
    }

    private Object report(String change) {
        if (failing) {
            throw new IllegalStateException("The database is down");
        }
        reports.add(change);
        return null;
    }

    @Test
    void repeatedSignalsHaveOneEffect() {
        connections.open("tab", PLAYER);
        connections.subscribe("tab", "1", EVENTS);
        connections.subscribe("tab", "1", EVENTS);
        connections.subscribe("tab", "2", FRAMES);
        connections.unsubscribe("tab", "1");
        connections.unsubscribe("tab", "1");
        connections.unsubscribe("tab", "unknown");
        assertThat(reports).containsExactly("back");

        connections.close("tab");
        connections.close("tab");
        connections.close("unknown");

        assertThat(reports).containsExactly("back", "away");
    }

    @Test
    void aSubscriptionIdIsNotReusedForAnotherDestination() {
        connections.open("tab", PLAYER);
        connections.subscribe("tab", "1", EVENTS);

        assertRefused(RealtimeRefusal.MALFORMED, () -> connections.subscribe("tab", "1", FRAMES));
        assertRefused(RealtimeRefusal.MALFORMED, () -> connections.subscribe("tab", null, FRAMES));
    }

    @Test
    void eachMatchHasItsOwnPresence() {
        connections.open("tab", PLAYER);
        connections.subscribe("tab", "1", EVENTS);
        connections.subscribe("tab", "2", "/topic/matches/" + OTHER_MATCH + "/events");
        connections.unsubscribe("tab", "1");
        connections.close("tab");

        assertThat(reports).containsExactly("back", "back", "away", "away");
    }

    @Test
    void aSubscriptionThatArrivesAfterTheEndDoesNotCount() {
        connections.open("tab", PLAYER);
        connections.close("tab");

        assertRefused(RealtimeRefusal.SESSION_ENDED, () -> connections.subscribe("tab", "1", EVENTS));
        assertRefused(RealtimeRefusal.SESSION_ENDED, () -> connections.frameReceived("tab"));
        assertThat(reports).isEmpty();
    }

    @Test
    @Timeout(20)
    void aConnectionThatEndsDuringItsSubscriptionLeavesNobodyPresent() throws Exception {
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        when(matches.isParticipant(MATCH, PLAYER)).then(_ -> {
            checking.countDown();
            return proceed.await(10, TimeUnit.SECONDS);
        });
        connections.open("tab", PLAYER);
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            Future<?> subscribing = threads.submit(() -> connections.subscribe("tab", "1", EVENTS));
            checking.await();
            Future<?> closing = threads.submit(() -> connections.close("tab"));
            proceed.countDown();
            subscribing.get();
            closing.get();
        }

        assertThat(reports).containsExactly("back", "away");
    }

    @Test
    @Timeout(30)
    void simultaneousTabsReportTheChangesInOrder() throws Exception {
        PlayerConnections manyTabs = new PlayerConnections(
                rooms, matches, presence, new ConnectionLimits(100, 3, 5), Clock.systemUTC());
        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            List<Future<?>> tabs = new ArrayList<>();
            for (int tab = 0; tab < 8; tab++) {
                String id = "tab" + tab;
                tabs.add(threads.submit(() -> {
                    for (int i = 0; i < 500; i++) {
                        manyTabs.open(id, PLAYER);
                        manyTabs.subscribe(id, "1", EVENTS);
                        manyTabs.close(id);
                    }
                }));
            }
            for (Future<?> tab : tabs) {
                tab.get();
            }
        }

        assertThat(reports).hasSizeGreaterThanOrEqualTo(2);
        for (int i = 0; i < reports.size(); i++) {
            assertThat(reports.get(i)).isEqualTo(i % 2 == 0 ? "back" : "away");
        }
        assertThat(reports.getLast()).isEqualTo("away");
    }

    @Test
    void aReturnThatWasNotStoredIsNotAPresence() {
        connections.open("tab", PLAYER);
        failing = true;
        assertThatIllegalStateException().isThrownBy(() -> connections.subscribe("tab", "1", EVENTS));
        failing = false;

        connections.close("tab");
        assertThat(reports).isEmpty();

        connections.open("tab", PLAYER);
        connections.subscribe("tab", "1", EVENTS);
        assertThat(reports).containsExactly("back");
    }

    @Test
    void anAbsenceThatWasNotStoredIsTriedAgain() {
        loseTheConnectionWhileFailing();
        retries.removeFirst().run();
        assertThat(reports).containsExactly("back");

        failing = false;
        retries.removeFirst().run();

        assertThat(reports).containsExactly("back", "away");
        assertThat(retries).isEmpty();
    }

    @Test
    void anOldAbsenceIsForgottenIfThePlayerCameBack() {
        loseTheConnectionWhileFailing();
        failing = false;
        connections.open("new", PLAYER);
        connections.subscribe("new", "1", EVENTS);

        retries.removeFirst().run();

        assertThat(reports).containsExactly("back", "back");
    }

    @Test
    void retriesEnd() {
        loseTheConnectionWhileFailing();
        int attempts = 1;
        while (!retries.isEmpty()) {
            retries.removeFirst().run();
            attempts++;
        }

        assertThat(attempts).isEqualTo(12);
    }

    private void loseTheConnectionWhileFailing() {
        connections.open("tab", PLAYER);
        connections.subscribe("tab", "1", EVENTS);
        failing = true;
        connections.close("tab");
    }

    @Test
    void theEndOfTheServerIsNotAnAbsenceOfThePlayers() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(AttendanceService.class, () -> attendance);
            context.registerBean("taskScheduler", TaskScheduler.class, () -> scheduler);
            context.registerBean(Clock.class, Clock::systemUTC);
            context.register(MatchPresence.class);
            context.refresh();
            connections = new PlayerConnections(rooms, matches, context.getBean(MatchPresence.class),
                    new ConnectionLimits(3, 3, 5), Clock.systemUTC());
            connections.open("tab", PLAYER);
            connections.subscribe("tab", "1", EVENTS);
        }

        connections.close("tab");

        assertThat(reports).containsExactly("back");
    }

    @Test
    void limitsConnectionsSubscriptionsAndFrames() {
        connections.open("1", PLAYER);
        connections.open("2", PLAYER);
        connections.open("3", PLAYER);
        assertRefused(RealtimeRefusal.LIMIT_EXCEEDED, () -> connections.open("4", PLAYER));
        assertThatCode(() -> connections.open("other", new UUID(1, 2))).doesNotThrowAnyException();
        connections.close("1");
        assertThatCode(() -> connections.open("4", PLAYER)).doesNotThrowAnyException();

        connections.subscribe("2", "a", EVENTS);
        connections.subscribe("2", "b", FRAMES);
        connections.subscribe("2", "c", "/user/queue/errors");
        assertRefused(RealtimeRefusal.LIMIT_EXCEEDED,
                () -> connections.subscribe("2", "d", "/user/queue/notifications"));

        for (int frame = 0; frame < 5; frame++) {
            connections.frameReceived("3");
        }
        now = START.plusSeconds(10).minusNanos(1);
        assertRefused(RealtimeRefusal.LIMIT_EXCEEDED, () -> connections.frameReceived("3"));
        now = START.plusSeconds(10);
        assertThatCode(() -> connections.frameReceived("3")).doesNotThrowAnyException();
    }

    @Test
    void onlyTheExactTextOfAnIdIsADestination() {
        connections.open("tab", PLAYER);
        for (String destination : List.of("/topic/matches/2-0-0-0-1/events", EVENTS + "/", EVENTS + "\n",
                "/topic/matches/ABCDEF00-0000-0000-0000-000000000001/events", "/topic/rooms/" + MATCH + "/frames")) {
            assertRefused(RealtimeRefusal.NOT_ALLOWED, () -> connections.subscribe("tab", "1", destination));
        }
        assertRefused(RealtimeRefusal.NOT_ALLOWED, () -> connections.subscribe("tab", "1", null));
    }

    private static void assertRefused(RealtimeRefusal refusal, ThrowingCallable action) {
        assertThatExceptionOfType(RealtimeRefusedException.class).isThrownBy(action)
                .extracting(RealtimeRefusedException::refusal).isEqualTo(refusal);
    }
}

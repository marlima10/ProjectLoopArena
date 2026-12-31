package br.com.discstrike.match.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Threads meet at latches; the timeout only turns a deadlock into a failure. */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class MatchLocksTest {

    private static final UUID MATCH = new UUID(0, 1);
    private static final UUID OTHER_MATCH = new UUID(0, 2);

    private final MatchLocks locks = new MatchLocks();

    @Test
    void theSameMatchWaitsForItsTurn() throws Exception {
        List<String> order = new ArrayList<>();
        CountDownLatch firstIsInside = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        Thread first = Thread.ofPlatform().start(() -> locks.runExclusively(MATCH, () -> {
            order.add("first in");
            firstIsInside.countDown();
            await(releaseFirst);
            return order.add("first out");
        }));
        firstIsInside.await();
        Thread second = Thread.ofPlatform().start(() -> locks.runExclusively(MATCH, () -> order.add("second in")));
        while (second.getState() != Thread.State.WAITING) {
            assertThat(second.isAlive()).as("the second thread did not wait").isTrue();
            Thread.onSpinWait();
        }

        releaseFirst.countDown();
        first.join();
        second.join();

        assertThat(order).containsExactly("first in", "first out", "second in");
        assertThat(locks.size()).isZero();
    }

    @Test
    void anotherMatchDoesNotWait() throws Exception {
        CountDownLatch bothInside = new CountDownLatch(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (UUID match : List.of(MATCH, OTHER_MATCH)) {
                results.add(executor.submit(() -> locks.runExclusively(match, () -> {
                    bothInside.countDown();
                    return await(bothInside);
                })));
            }
            for (Future<Boolean> result : results) {
                assertThat(result.get()).isTrue();
            }
        }
    }

    @Test
    void aFailureReleasesTheMatch() {
        assertThatThrownBy(() -> locks.runExclusively(MATCH, () -> {
            throw new IllegalStateException("failed");
        })).hasMessage("failed");

        assertThat(locks.size()).isZero();
        assertThat(locks.<String>runExclusively(MATCH, () -> "next")).isEqualTo("next");
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}

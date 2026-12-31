package br.com.discstrike.match.application;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/** One lock per match in use, served in order of arrival. Enough while a single process runs the matches (ADR 008). */
final class MatchLocks {

    private final ConcurrentMap<UUID, MatchLock> inUse = new ConcurrentHashMap<>();

    <T> T runExclusively(UUID matchId, Supplier<T> action) {
        MatchLock lock = inUse.compute(matchId, (_, current) -> {
            MatchLock acquired = current == null ? new MatchLock() : current;
            acquired.users++;
            return acquired;
        });
        lock.mutex.lock();
        try {
            return action.get();
        } finally {
            lock.mutex.unlock();
            inUse.computeIfPresent(matchId, (_, current) -> --current.users == 0 ? null : current);
        }
    }

    int size() {
        return inUse.size();
    }

    private static final class MatchLock {

        private final ReentrantLock mutex = new ReentrantLock(true);
        /** Holder and waiters; changes only inside the atomic operations of the map. */
        private int users;
    }
}

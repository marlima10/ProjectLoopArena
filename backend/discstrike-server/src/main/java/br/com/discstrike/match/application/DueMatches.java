package br.com.discstrike.match.application;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the matches found by a search to an executor. The database is the only memory of what is due, so it survives
 * a restart, and a signal that fails is found again by a later search.
 *
 * @param <T> signal found by the search
 */
final class DueMatches<T> {

    static final int BATCH_SIZE = 100;

    private static final Logger LOG = LoggerFactory.getLogger(DueMatches.class);

    /** Ordered search for one page of signals. */
    @FunctionalInterface
    interface Search<T> {

        List<T> page(Optional<T> after, int limit);
    }

    private final Search<T> search;
    private final Function<T, UUID> matchOf;
    private final Consumer<T> handler;
    private final Executor executor;
    private final Set<UUID> inProgress = ConcurrentHashMap.newKeySet();
    /** Where the next search continues; empty to start again from the oldest signal. */
    private Optional<T> lastSearched = Optional.empty();

    DueMatches(Search<T> search, Function<T, UUID> matchOf, Consumer<T> handler, Executor executor) {
        this.search = search;
        this.matchOf = matchOf;
        this.handler = handler;
        this.executor = executor;
    }

    /**
     * Sends one batch, without waiting; a match still being handled is not sent again. Each call continues from the
     * previous one, so matches that are stuck or failing do not hide the others.
     */
    synchronized void dispatch() {
        List<T> due = search.page(lastSearched, BATCH_SIZE);
        lastSearched = due.size() < BATCH_SIZE ? Optional.empty() : Optional.of(due.getLast());
        due.forEach(this::dispatch);
    }

    private void dispatch(T signal) {
        UUID matchId = matchOf.apply(signal);
        if (!inProgress.add(matchId)) {
            return;
        }
        try {
            executor.execute(() -> handle(matchId, signal));
        } catch (RejectedExecutionException exception) {
            inProgress.remove(matchId);
            LOG.warn("No capacity to handle match {}; it will be tried again", matchId);
        }
    }

    private void handle(UUID matchId, T signal) {
        try {
            handler.accept(signal);
        } catch (RuntimeException exception) {
            LOG.error("Could not apply {}; it will be tried again", signal, exception);
        } finally {
            inProgress.remove(matchId);
        }
    }
}

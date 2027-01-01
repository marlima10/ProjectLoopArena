package br.com.discstrike.match.application;

import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchTransition;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The only way to change a match in progress: one change at a time per match, each in its own transaction. The change
 * that ends the match also reopens its room.
 */
@Service
public class MatchCoordinator {

    private final MatchRepository matches;
    private final RoomService rooms;
    private final TransactionOperations transaction;
    private final MatchLocks locks = new MatchLocks();

    public MatchCoordinator(MatchRepository matches, RoomService rooms, TransactionOperations transaction) {
        this.matches = matches;
        this.rooms = rooms;
        this.transaction = transaction;
    }

    /**
     * Gives the current match to {@code decision} and stores the transition it returns, if any. The decision runs
     * inside the transaction, so it must be short: no simulation, waiting or network.
     *
     * @return the transition, already committed; empty if the decision changed nothing
     * @throws IllegalStateException if called inside a transaction, whose commit would come after the next change,
     *     or if the transition is not the next version of the given match
     */
    public Optional<MatchTransition> coordinate(UUID matchId, Function<Match, Optional<MatchTransition>> decision) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A match cannot be coordinated inside another transaction");
        }
        return runExclusively(matchId, () -> decide(matchId, decision));
    }

    /**
     * Waits for the turn of the match without reading it, for actions that do not depend on its state or cannot read
     * it. The action has its own transaction and must not change the official state.
     */
    <T> T runExclusively(UUID matchId, Supplier<T> action) {
        return locks.runExclusively(matchId, () -> transaction.execute(_ -> action.get()));
    }

    private Optional<MatchTransition> decide(UUID matchId, Function<Match, Optional<MatchTransition>> decision) {
        Match match = matches.findById(matchId).orElseThrow(() -> new MatchNotFoundException(matchId));
        Optional<MatchTransition> transition = decision.apply(match);
        transition.ifPresent(next -> {
            requireNextVersion(match, next.match());
            matches.save(next);
            if (next.match().isOver()) {
                rooms.finishMatch(next.match().roomId());
            }
        });
        return transition;
    }

    private static void requireNextVersion(Match current, Match next) {
        if (!next.id().equals(current.id()) || next.stateVersion() != current.stateVersion() + 1) {
            throw new IllegalStateException("Match %s in version %d cannot become match %s in version %d".formatted(
                    current.id(), current.stateVersion(), next.id(), next.stateVersion()));
        }
    }
}

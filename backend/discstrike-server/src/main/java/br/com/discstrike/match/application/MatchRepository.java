package br.com.discstrike.match.application;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchDeadline;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MatchRepository {

    /**
     * Stores the new match with its players, first round, initial checkpoint and events, and announces them as
     * {@link #save} does.
     */
    void create(MatchTransition started);

    /** @throws UnreadableMatchException if the stored state is missing or in a format this server does not know */
    Optional<Match> findById(UUID id);

    /**
     * One page of the deadlines that are over, oldest first and then by match.
     *
     * @param after last deadline of the previous page; empty for the first page
     */
    List<MatchDeadline> findDue(Instant now, Optional<MatchDeadline> after, int limit);

    /**
     * Stores the match, its checkpoint, its events and its rounds, including one that starts now. Shots belong to
     * who makes the transition.
     *
     * <p>The stored events are also announced, in a {@link MatchEventsStored} that belongs to the current transaction.
     *
     * @throws StaleMatchStateException if the stored match is not in the version right before this one
     */
    void save(MatchTransition transition);

    /** Whether the team was marked as ready in the interval after that round. */
    boolean wasReady(UUID matchId, int roundNumber, Team team);
}

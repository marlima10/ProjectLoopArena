package br.com.discstrike.match.application;

import br.com.discstrike.match.domain.ExpiredTurn;
import br.com.discstrike.match.domain.Shot;
import br.com.discstrike.match.domain.ShotSettlement;
import br.com.discstrike.match.domain.ShotStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ShotRepository {

    /** Command already accepted, with the hash that tells whether a new request repeats it. */
    record AcceptedCommand(UUID shotId, ShotStatus status, String bodyHash) {}

    /** Accepted shot still without an outcome. */
    record PendingShot(UUID matchId, UUID shotId, long acceptedStateVersion, Instant acceptedAt) {}

    /** Shot that put the match in simulation. */
    record SimulatedShot(UUID shotId, ShotStatus status, Instant acceptedAt) {}

    Optional<AcceptedCommand> findCommand(UUID matchId, UUID playerId, UUID commandId);

    /** Stores the shot in the transaction of the match transition that starts it. */
    void accept(Shot shot, String bodyHash);

    /**
     * Whether the shot still waits for its result.
     *
     * @param acceptedStateVersion version of the match created by the shot, where its simulation starts
     */
    boolean isAccepted(UUID matchId, UUID shotId, long acceptedStateVersion);

    /** Stores the end of an accepted shot in the transaction of the match transition that follows it. */
    void settle(ShotSettlement settlement);

    /** Stores an attempt lost without a launch, in the transaction of the match transition that follows it. */
    void expire(ExpiredTurn expired);

    /**
     * One page of the shots accepted up to {@code limit} that are still pending, oldest first and then by match.
     *
     * @param after last shot of the previous page; empty for the first page
     */
    List<PendingShot> findPending(Instant limit, Optional<PendingShot> after, int size);

    /** Launch accepted in that version of the match. */
    Optional<SimulatedShot> findSimulated(UUID matchId, long acceptedStateVersion);

    /**
     * Gives up on simulating a shot, which keeps its command and has no result.
     *
     * @return false if the shot was no longer pending, and nothing changed
     */
    boolean failRecovery(UUID shotId);
}

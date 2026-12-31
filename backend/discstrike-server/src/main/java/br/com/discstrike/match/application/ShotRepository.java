package br.com.discstrike.match.application;

import br.com.discstrike.match.domain.ExpiredTurn;
import br.com.discstrike.match.domain.Shot;
import br.com.discstrike.match.domain.ShotSettlement;
import br.com.discstrike.match.domain.ShotStatus;
import java.util.Optional;
import java.util.UUID;

public interface ShotRepository {

    /** Command already accepted, with the hash that tells whether a new request repeats it. */
    record AcceptedCommand(UUID shotId, ShotStatus status, String bodyHash) {}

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
}

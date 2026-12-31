package br.com.discstrike.match.application;

import br.com.discstrike.match.domain.Shot;
import br.com.discstrike.match.domain.ShotStatus;
import java.util.Optional;
import java.util.UUID;

public interface ShotRepository {

    /** Command already accepted, with the hash that tells whether a new request repeats it. */
    record AcceptedCommand(UUID shotId, ShotStatus status, String bodyHash) {}

    Optional<AcceptedCommand> findCommand(UUID matchId, UUID playerId, UUID commandId);

    /** Stores the shot in the transaction of the match transition that starts it. */
    void accept(Shot shot, String bodyHash);
}

package br.com.discstrike.match.application;

import br.com.discstrike.engine.model.DiscState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Whole table at one moment of a simulation, for display only. It is never stored.
 *
 * @param stateVersion version of the match created by the shot
 * @param frameSeq grows within the shot; a frame that would be late is skipped, so there may be gaps
 */
public record ShotFrame(
        UUID matchId, UUID shotId, long stateVersion, long frameSeq, int tick, Instant capturedAt,
        List<DiscState> discs) {

    public ShotFrame {
        discs = List.copyOf(discs);
    }
}

package br.com.discstrike.match.domain;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * End of a shot and the match that follows it, to be stored together.
 *
 * @param result empty when the shot was voided, because there is no official result
 */
public record ShotSettlement(UUID shotId, Optional<ShotResult> result, MatchTransition transition) {

    public ShotSettlement {
        Objects.requireNonNull(shotId, "shotId");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(transition, "transition");
    }

    public ShotStatus status() {
        return result.isPresent() ? ShotStatus.SETTLED : ShotStatus.VOIDED;
    }
}

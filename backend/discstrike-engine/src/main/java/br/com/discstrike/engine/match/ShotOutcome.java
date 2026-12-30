package br.com.discstrike.engine.match;

import br.com.discstrike.engine.physics.ShotMetrics;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Official outcome of a finished simulation. */
public sealed interface ShotOutcome {

    MatchState state();

    record Settled(MatchState state, List<UUID> removedDiscIds, ShotMetrics metrics) implements ShotOutcome {

        public Settled {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(metrics, "metrics");
            removedDiscIds = List.copyOf(removedDiscIds);
        }
    }

    /** The discs did not settle: the attempt was given back or, on a second failure, the match ended. */
    record Voided(MatchState state) implements ShotOutcome {

        public Voided {
            Objects.requireNonNull(state, "state");
        }
    }
}

package br.com.discstrike.engine.match;

import br.com.discstrike.engine.rules.LaunchRejection;
import java.util.Objects;

/** Result of a launch request: a new state being simulated, or a refusal that changes nothing. */
public sealed interface LaunchOutcome {

    record Accepted(MatchState state) implements LaunchOutcome {

        public Accepted {
            Objects.requireNonNull(state, "state");
        }
    }

    record Rejected(LaunchRejection reason) implements LaunchOutcome {

        public Rejected {
            Objects.requireNonNull(reason, "reason");
        }
    }
}

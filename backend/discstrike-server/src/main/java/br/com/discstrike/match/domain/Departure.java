package br.com.discstrike.match.domain;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.model.Team;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Why a match has to end outside the table.
 *
 * @param at when it was decided, which may be before it can be applied
 */
public sealed interface Departure {

    Instant at();

    /** Same departure, decided at another instant. */
    Departure decidedAt(Instant instant);

    MatchState apply(MatchEngine engine, MatchState state);

    record Resignation(Team winner, Instant at) implements Departure {

        public Resignation {
            Objects.requireNonNull(winner, "winner");
            Objects.requireNonNull(at, "at");
        }

        @Override
        public Departure decidedAt(Instant instant) {
            return new Resignation(winner, instant);
        }

        @Override
        public MatchState apply(MatchEngine engine, MatchState state) {
            return engine.resign(state, winner);
        }
    }

    /** @param winner empty when both players left */
    record Absence(Optional<Team> winner, Instant at) implements Departure {

        public Absence {
            Objects.requireNonNull(winner, "winner");
            Objects.requireNonNull(at, "at");
        }

        @Override
        public Departure decidedAt(Instant instant) {
            return new Absence(winner, instant);
        }

        @Override
        public MatchState apply(MatchEngine engine, MatchState state) {
            return engine.disconnect(state, winner);
        }
    }
}

package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.match.MatchState;

/** JSON stored in a checkpoint, in engine units. Any change to this format needs a new schema version. */
record CheckpointDocument(int schemaVersion, String lengthUnit, String angleUnit, String timeUnit, MatchState state) {

    private static final int CURRENT_SCHEMA = 1;

    CheckpointDocument {
        if (schemaVersion != CURRENT_SCHEMA) {
            throw new IllegalArgumentException("Unsupported schema version: " + schemaVersion);
        }
    }

    static CheckpointDocument of(MatchState state) {
        return new CheckpointDocument(CURRENT_SCHEMA, "cm", "rad", "s", state);
    }
}

package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.physics.PhysicsConfig;

/** JSON of the physics frozen in a match, in engine units. Any change to this format needs a new schema version. */
record PhysicsDocument(int schemaVersion, String lengthUnit, String angleUnit, String timeUnit, PhysicsConfig config) {

    private static final int CURRENT_SCHEMA = 1;

    PhysicsDocument {
        if (schemaVersion != CURRENT_SCHEMA) {
            throw new IllegalArgumentException("Unsupported schema version: " + schemaVersion);
        }
    }

    static PhysicsDocument of(PhysicsConfig config) {
        return new PhysicsDocument(CURRENT_SCHEMA, "cm", "rad", "s", config);
    }
}

package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.geometry.Units;
import br.com.discstrike.match.domain.ShotResult;
import java.util.List;
import java.util.UUID;

/** JSON stored with a settled shot, in public units like its launch. Any change needs a new schema version. */
record ShotResultDocument(
        int schemaVersion, List<MatchSnapshot.Disc> discs, MatchSnapshot.Tally score, List<UUID> removedDiscIds,
        Metrics metrics) {

    private static final int CURRENT_SCHEMA = 1;

    ShotResultDocument {
        if (schemaVersion != CURRENT_SCHEMA) {
            throw new IllegalArgumentException("Unsupported schema version: " + schemaVersion);
        }
    }

    /** What happened to the launched disc. */
    record Metrics(double distanceMm, int bounces, int hits) {

        static Metrics of(ShotResult result) {
            return new Metrics(Units.cmToMm(result.metrics().distance()), result.metrics().bounces(),
                    result.metrics().hits());
        }
    }

    static ShotResultDocument of(ShotResult result) {
        return new ShotResultDocument(CURRENT_SCHEMA, MatchSnapshot.Disc.listOf(result.discs()),
                MatchSnapshot.Tally.of(result.score()), result.removedDiscIds(), Metrics.of(result));
    }
}

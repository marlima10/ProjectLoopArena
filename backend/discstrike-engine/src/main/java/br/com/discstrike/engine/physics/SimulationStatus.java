package br.com.discstrike.engine.physics;

public enum SimulationStatus {
    RUNNING,
    SETTLED,
    /** The discs did not come to rest within the tick limit; there is no valid result. */
    UNSTABLE
}

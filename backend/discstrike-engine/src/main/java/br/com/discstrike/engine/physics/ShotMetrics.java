package br.com.discstrike.engine.physics;

/** What happened to the launched disc: distance travelled (cm), wall bounces and disc contacts. */
public record ShotMetrics(double distance, int bounces, int hits) {
}

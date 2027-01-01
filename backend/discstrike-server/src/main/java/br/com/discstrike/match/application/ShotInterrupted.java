package br.com.discstrike.match.application;

import br.com.discstrike.match.application.MatchView.SimulationStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * A shot could not be settled. It is not a durable event of the match, which did not change.
 *
 * @param status RECOVERING if it will be tried again, or FAILED_RECOVERY
 */
public record ShotInterrupted(UUID matchId, UUID shotId, SimulationStatus status, Instant occurredAt) {}

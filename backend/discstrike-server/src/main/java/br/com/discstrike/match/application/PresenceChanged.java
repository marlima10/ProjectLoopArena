package br.com.discstrike.match.application;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * An absence of a player started or ended. It is not a durable event of the match.
 *
 * @param returnDeadline first instant that is too late to come back; empty if the player is back
 */
public record PresenceChanged(UUID matchId, UUID playerId, Optional<Instant> returnDeadline, Instant occurredAt) {}

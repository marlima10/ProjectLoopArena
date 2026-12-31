package br.com.discstrike.match.application;

import br.com.discstrike.match.domain.ShotStatus;
import java.util.UUID;

/**
 * Answer to a launch that is already committed.
 *
 * @param stateVersion current version of the match
 * @param repeated whether the command had been accepted before this request
 */
public record ShotReceipt(UUID shotId, ShotStatus status, long stateVersion, boolean repeated) {}

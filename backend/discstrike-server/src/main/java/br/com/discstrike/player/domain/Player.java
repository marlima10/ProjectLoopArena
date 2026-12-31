package br.com.discstrike.player.domain;

import java.util.Objects;
import java.util.UUID;

public record Player(UUID id, DisplayName displayName, PlayerStatus status) {

    public Player {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(status, "status");
    }

    public boolean isActive() {
        return status == PlayerStatus.ACTIVE;
    }
}

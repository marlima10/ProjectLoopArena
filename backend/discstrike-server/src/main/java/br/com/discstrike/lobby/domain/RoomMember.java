package br.com.discstrike.lobby.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record RoomMember(UUID playerId, int seat, boolean ready, Instant joinedAt) {

    public RoomMember {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(joinedAt, "joinedAt");
    }

    RoomMember withReady(boolean value) {
        return new RoomMember(playerId, seat, value, joinedAt);
    }
}

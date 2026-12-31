package br.com.discstrike.lobby.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RoomPage(List<Item> items, long totalItems) {

    public RoomPage {
        items = List.copyOf(items);
    }

    public record Item(UUID id, String name, UUID ownerId, Instant createdAt) {}
}

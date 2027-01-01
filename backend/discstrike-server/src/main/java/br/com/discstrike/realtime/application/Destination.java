package br.com.discstrike.realtime.application;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Addresses of docs/WEBSOCKET.md that a player may subscribe to. The text must match exactly: the broker understands
 * wildcards, and one of them would reach the rooms and matches of everyone.
 */
sealed interface Destination {

    record RoomEvents(UUID roomId) implements Destination {}

    /** Events or frames of a match. */
    record MatchUpdates(UUID matchId) implements Destination {}

    /** Queue that the server resolves to the player of the session. */
    record OwnQueue() implements Destination {}

    Set<String> OWN_QUEUES = Set.of("/user/queue/notifications", "/user/queue/errors");
    Pattern TOPIC = Pattern.compile(
            "/topic/(rooms|matches)/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/(events|frames)");

    /** Empty for anything that is not in the catalog. */
    static Optional<Destination> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        if (OWN_QUEUES.contains(text)) {
            return Optional.of(new OwnQueue());
        }
        Matcher topic = TOPIC.matcher(text);
        if (!topic.matches()) {
            return Optional.empty();
        }
        UUID id = UUID.fromString(topic.group(2));
        if (topic.group(1).equals("matches")) {
            return Optional.of(new MatchUpdates(id));
        }
        return topic.group(3).equals("events") ? Optional.of(new RoomEvents(id)) : Optional.empty();
    }
}

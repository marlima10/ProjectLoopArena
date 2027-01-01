package br.com.discstrike.realtime.application;

import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.match.application.MatchQueryService;
import br.com.discstrike.realtime.application.Destination.MatchUpdates;
import br.com.discstrike.realtime.application.Destination.OwnQueue;
import br.com.discstrike.realtime.application.Destination.RoomEvents;
import br.com.discstrike.realtime.application.MatchPresence.Subscription;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Service;

/**
 * Open connections of the players: what each one may subscribe to, its limits and the presence that results from it.
 * The transport tells what happened, from any thread and in any order around the end of a connection.
 */
@Service
public class PlayerConnections {

    private final RoomService rooms;
    private final MatchQueryService matches;
    private final MatchPresence presence;
    private final ConnectionLimits limits;
    private final Clock clock;
    private final ConcurrentMap<String, Connection> open = new ConcurrentHashMap<>();

    PlayerConnections(
            RoomService rooms, MatchQueryService matches, MatchPresence presence, ConnectionLimits limits,
            Clock clock) {
        this.rooms = rooms;
        this.matches = matches;
        this.presence = presence;
        this.limits = limits;
        this.clock = clock;
    }

    /** Its fields change only while it is locked. */
    private static final class Connection {

        private final UUID playerId;
        private final Map<String, String> destinations = new HashMap<>();
        private boolean closed;
        private Instant windowEnd = Instant.MIN;
        private int frames;

        private Connection(UUID playerId) {
            this.playerId = playerId;
        }
    }

    public synchronized void open(String connectionId, UUID playerId) {
        long current = open.values().stream().filter(connection -> connection.playerId.equals(playerId)).count();
        if (current >= limits.connectionsPerPlayer()) {
            throw new RealtimeRefusedException(RealtimeRefusal.LIMIT_EXCEEDED);
        }
        open.put(connectionId, new Connection(playerId));
    }

    /** Counts a frame sent by the client. */
    public void frameReceived(String connectionId) {
        Connection connection = find(connectionId);
        synchronized (connection) {
            Instant now = clock.instant();
            if (!now.isBefore(connection.windowEnd)) {
                connection.windowEnd = now.plus(ConnectionLimits.WINDOW);
                connection.frames = 0;
            }
            connection.frames++;
            if (connection.frames > limits.framesPerWindow()) {
                throw new RealtimeRefusedException(RealtimeRefusal.LIMIT_EXCEEDED);
            }
        }
    }

    /**
     * Authorizes the subscription and, if it is to a match, registers the presence of the player. Repeating it
     * changes nothing.
     */
    public void subscribe(String connectionId, String subscriptionId, String destination) {
        if (subscriptionId == null) {
            throw new RealtimeRefusedException(RealtimeRefusal.MALFORMED);
        }
        Destination target = Destination.parse(destination)
                .orElseThrow(() -> new RealtimeRefusedException(RealtimeRefusal.NOT_ALLOWED));
        Connection connection = find(connectionId);
        synchronized (connection) {
            if (connection.closed) {
                throw new RealtimeRefusedException(RealtimeRefusal.SESSION_ENDED);
            }
            String current = connection.destinations.get(subscriptionId);
            if (destination.equals(current)) {
                return;
            }
            if (current != null) {
                throw new RealtimeRefusedException(RealtimeRefusal.MALFORMED);
            }
            if (connection.destinations.size() >= limits.subscriptionsPerConnection()) {
                throw new RealtimeRefusedException(RealtimeRefusal.LIMIT_EXCEEDED);
            }
            if (!mayRead(target, connection.playerId)) {
                throw new RealtimeRefusedException(RealtimeRefusal.NOT_ALLOWED);
            }
            if (target instanceof MatchUpdates match) {
                presence.arrived(
                        match.matchId(), connection.playerId, new Subscription(connectionId, subscriptionId));
            }
            connection.destinations.put(subscriptionId, destination);
        }
    }

    /** An unknown subscription is ignored. */
    public void unsubscribe(String connectionId, String subscriptionId) {
        Connection connection = find(connectionId);
        synchronized (connection) {
            String destination = connection.destinations.remove(subscriptionId);
            if (destination != null) {
                leave(connectionId, connection.playerId, subscriptionId, destination);
            }
        }
    }

    /** Ends the connection and all its subscriptions. Safe to repeat. */
    public void close(String connectionId) {
        Connection connection = open.remove(connectionId);
        if (connection == null) {
            return;
        }
        synchronized (connection) {
            connection.closed = true;
            connection.destinations.forEach((subscriptionId, destination) ->
                    leave(connectionId, connection.playerId, subscriptionId, destination));
            connection.destinations.clear();
        }
    }

    /**
     * Membership of a room can end after the subscription was authorized, so it is checked again for each event. The
     * players of a match never change. A connection that ended receives nothing else, not even the news of its own
     * absence.
     */
    public boolean mayReceive(String connectionId, String destination) {
        Connection connection = open.get(connectionId);
        if (connection == null) {
            return false;
        }
        return !(Destination.parse(destination).orElse(null) instanceof RoomEvents room)
                || mayRead(room, connection.playerId);
    }

    private boolean mayRead(Destination destination, UUID playerId) {
        return switch (destination) {
            case RoomEvents room -> rooms.isMember(room.roomId(), playerId);
            case MatchUpdates match -> matches.isParticipant(match.matchId(), playerId);
            case OwnQueue _ -> true;
        };
    }

    private void leave(String connectionId, UUID playerId, String subscriptionId, String destination) {
        if (Destination.parse(destination).orElseThrow() instanceof MatchUpdates match) {
            presence.left(match.matchId(), playerId, new Subscription(connectionId, subscriptionId));
        }
    }

    private Connection find(String connectionId) {
        Connection connection = open.get(connectionId);
        if (connection == null) {
            throw new RealtimeRefusedException(RealtimeRefusal.SESSION_ENDED);
        }
        return connection;
    }
}

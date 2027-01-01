package br.com.discstrike.shared;

/**
 * Sends messages to the players subscribed to a topic of docs/WEBSOCKET.md. It never waits for a player, and who is
 * not connected misses the message: the REST API is the way to recover.
 *
 * <p>Each connection receives its messages in the order of the calls, even when they belong to different topics.
 */
public interface TopicPublisher {

    /** @param message object written as JSON */
    void publish(String topic, Object message);

    /** Sends a message that soon loses its value. A connection still busy with an earlier message does not get it. */
    void publishPerishable(String topic, Object message);
}

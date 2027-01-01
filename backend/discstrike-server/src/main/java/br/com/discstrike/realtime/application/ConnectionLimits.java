package br.com.discstrike.realtime.application;

import java.time.Duration;

/** @param framesPerWindow frames accepted from one connection in each {@link #WINDOW}, heartbeats included */
public record ConnectionLimits(int connectionsPerPlayer, int subscriptionsPerConnection, int framesPerWindow) {

    public static final Duration WINDOW = Duration.ofSeconds(10);

    public ConnectionLimits {
        if (connectionsPerPlayer < 1 || subscriptionsPerConnection < 1 || framesPerWindow < 1) {
            throw new IllegalArgumentException("Limits must be positive");
        }
    }
}

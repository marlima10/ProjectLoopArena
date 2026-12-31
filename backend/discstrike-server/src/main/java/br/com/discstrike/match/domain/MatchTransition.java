package br.com.discstrike.match.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Match after a change and what happened in it, to be stored together.
 *
 * @param events in order; the last one has the sequence {@link Match#lastEventSeq()}
 */
public record MatchTransition(Match match, List<MatchEvent> events, Instant occurredAt) {

    public MatchTransition {
        Objects.requireNonNull(match, "match");
        Objects.requireNonNull(occurredAt, "occurredAt");
        events = List.copyOf(events);
    }

    public long firstEventSeq() {
        return match.lastEventSeq() - events.size() + 1;
    }
}

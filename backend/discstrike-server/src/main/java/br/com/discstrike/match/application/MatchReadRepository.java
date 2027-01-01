package br.com.discstrike.match.application;

import br.com.discstrike.engine.match.EndReason;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.domain.ShotStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Queries for the players. Nothing read here decides a change of a match. */
public interface MatchReadRepository {

    /**
     * Attempt of a team.
     *
     * @param kind LAUNCH or TIMEOUT
     * @param stateVersion current version of the match
     * @param settledAt null while there is no outcome
     * @param resultJson stored result, in public units; null if there is none
     */
    record ShotDetails(
            UUID id, String kind, Team team, int roundNumber, int attempt, ShotStatus status,
            long acceptedStateVersion, long stateVersion, Instant acceptedAt, Instant settledAt, String resultJson) {}

    /** @param payloadJson stored payload, in public units */
    record StoredEvent(
            UUID id, long eventSeq, long stateVersion, String type, int schemaVersion, String payloadJson,
            Instant occurredAt) {}

    /** @param lastEventSeq latest event of the match, which may be after this page */
    record EventPage(List<StoredEvent> items, long lastEventSeq) {

        public EventPage {
            items = List.copyOf(items);
        }
    }

    /**
     * Match seen by one of its players.
     *
     * @param team team of that player
     * @param winnerTeam null while playing or when nobody won
     * @param endReason null while playing
     * @param endedAt null while playing
     */
    record PlayedMatch(
            UUID matchId, MatchPhase phase, Team team, UUID opponentId, long redRoundWins, long blueRoundWins,
            Team winnerTeam, EndReason endReason, Instant startedAt, Instant endedAt) {}

    record HistoryPage(List<PlayedMatch> items, long totalItems) {

        public HistoryPage {
            items = List.copyOf(items);
        }
    }

    boolean isParticipant(UUID matchId, UUID playerId);

    /** Empty also when the shot belongs to another match. */
    Optional<ShotDetails> findShot(UUID matchId, UUID shotId);

    /** Events that are still stored, in order, from the first one after {@code afterSeq}. */
    EventPage findEvents(UUID matchId, long afterSeq, int limit);

    /** Matches of the player, including one in progress, newest first. */
    HistoryPage findHistory(UUID playerId, int page, int size);
}

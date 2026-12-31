package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.domain.Match;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** The payload schema version keeps the database default, 1. */
@Entity
@Table(name = "match_event")
class MatchEventEntity {

    @Id
    private UUID id;
    @Column(name = "match_id", nullable = false)
    private UUID matchId;
    @Column(name = "event_seq", nullable = false)
    private long eventSeq;
    @Column(name = "state_version", nullable = false)
    private long stateVersion;
    @Column(name = "event_type", nullable = false)
    private String eventType;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private String payload;
    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected MatchEventEntity() {
        // Required by JPA.
    }

    MatchEventEntity(Match match, long eventSeq, String eventType, String payloadJson, Instant occurredAt) {
        id = UUID.randomUUID();
        matchId = match.id();
        this.eventSeq = eventSeq;
        stateVersion = match.stateVersion();
        this.eventType = eventType;
        payload = payloadJson;
        this.occurredAt = occurredAt;
    }
}

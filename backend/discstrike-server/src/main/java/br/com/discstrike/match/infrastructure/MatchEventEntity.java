package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.MatchReadRepository.StoredEvent;
import br.com.discstrike.match.domain.Match;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "match_event")
class MatchEventEntity {

    /** Format of the payloads written by this server. */
    private static final short SCHEMA_VERSION = 1;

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
    @Column(name = "schema_version", nullable = false)
    private short schemaVersion;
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
        schemaVersion = SCHEMA_VERSION;
        payload = payloadJson;
        this.occurredAt = occurredAt;
    }

    StoredEvent toStored() {
        return new StoredEvent(id, eventSeq, stateVersion, eventType, schemaVersion, payload, occurredAt);
    }
}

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

@Entity
@Table(name = "match_checkpoint")
class MatchCheckpointEntity {

    @Id
    private UUID id;
    @Column(name = "match_id", nullable = false)
    private UUID matchId;
    @Column(name = "state_version", nullable = false)
    private long stateVersion;
    @Column(name = "last_event_seq", nullable = false)
    private long lastEventSeq;
    @Column(name = "last_settled_shot_id")
    private UUID lastSettledShotId;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private String state;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected MatchCheckpointEntity() {
        // Required by JPA.
    }

    /** @param lastSettledShotId latest shot with a result, even if it is older; null if there is none */
    MatchCheckpointEntity(Match match, UUID lastSettledShotId, String stateJson, Instant createdAt) {
        id = UUID.randomUUID();
        matchId = match.id();
        stateVersion = match.stateVersion();
        lastEventSeq = match.lastEventSeq();
        this.lastSettledShotId = lastSettledShotId;
        state = stateJson;
        this.createdAt = createdAt;
    }

    UUID matchId() {
        return matchId;
    }

    UUID lastSettledShotId() {
        return lastSettledShotId;
    }

    String state() {
        return state;
    }
}

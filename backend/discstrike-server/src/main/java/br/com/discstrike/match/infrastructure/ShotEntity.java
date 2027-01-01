package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.application.MatchReadRepository.ShotDetails;
import br.com.discstrike.match.application.ShotRepository.AcceptedCommand;
import br.com.discstrike.match.domain.ExpiredTurn;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.Shot;
import br.com.discstrike.match.domain.ShotStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Attempt of a player: a launch, in the public units, or a timeout, which has neither launch data nor result. The
 * result of a launch exists only when it is settled, never when voided.
 */
@Entity
@Table(name = "shot")
class ShotEntity {

    @Id
    private UUID id;
    @Column(name = "match_id", nullable = false)
    private UUID matchId;
    @Column(name = "round_id", nullable = false)
    private UUID roundId;
    @Column(name = "match_player_id", nullable = false)
    private UUID matchPlayerId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Team team;
    @Column(name = "team_attempt", nullable = false)
    private short teamAttempt;
    @Column(nullable = false)
    private String kind;
    @Column(name = "command_id")
    private UUID commandId;
    @Column(name = "body_hash")
    private byte[] bodyHash;
    @Column(name = "request_state_version")
    private Long requestStateVersion;
    @Column(name = "accepted_state_version", nullable = false)
    private long acceptedStateVersion;
    @Column(name = "x_mm", precision = 7, scale = 3)
    private BigDecimal xMm;
    @Column(name = "y_mm", precision = 7, scale = 3)
    private BigDecimal yMm;
    @Column(name = "angle_deg", precision = 6, scale = 3)
    private BigDecimal angleDeg;
    @Column(name = "power_pct", precision = 6, scale = 3)
    private BigDecimal powerPct;
    @Column(name = "spin_deg_s", precision = 7, scale = 3)
    private BigDecimal spinDegPerSec;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ShotStatus status;
    @JdbcTypeCode(SqlTypes.JSON)
    private String result;
    @Column(name = "accepted_at", nullable = false)
    private Instant acceptedAt;
    @Column(name = "settled_at")
    private Instant settledAt;

    protected ShotEntity() {
        // Required by JPA.
    }

    ShotEntity(Shot shot, UUID roundId, UUID matchPlayerId, String bodyHash) {
        LaunchRequest request = shot.request();
        id = shot.id();
        matchId = shot.matchId();
        this.roundId = roundId;
        this.matchPlayerId = matchPlayerId;
        team = shot.team();
        teamAttempt = (short) shot.attempt();
        kind = "LAUNCH";
        commandId = request.commandId();
        this.bodyHash = HexFormat.of().parseHex(bodyHash);
        requestStateVersion = request.expectedStateVersion();
        acceptedStateVersion = shot.acceptedStateVersion();
        xMm = request.xMm();
        yMm = request.yMm();
        angleDeg = request.angleDeg();
        powerPct = request.powerPct();
        spinDegPerSec = request.spinDegPerSec();
        status = ShotStatus.ACCEPTED;
        acceptedAt = shot.acceptedAt();
    }

    ShotEntity(ExpiredTurn expired, UUID roundId, UUID matchPlayerId) {
        id = expired.shotId();
        matchId = expired.transition().match().id();
        this.roundId = roundId;
        this.matchPlayerId = matchPlayerId;
        team = expired.team();
        teamAttempt = (short) expired.attempt();
        kind = "TIMEOUT";
        acceptedStateVersion = expired.transition().match().stateVersion();
        status = ShotStatus.SETTLED;
        acceptedAt = expired.transition().occurredAt();
        settledAt = acceptedAt;
    }

    /** @param resultJson null when the shot was voided */
    void settle(ShotStatus finalStatus, String resultJson, Instant now) {
        if (status != ShotStatus.ACCEPTED) {
            throw new IllegalStateException("Shot " + id + " is already " + status);
        }
        status = finalStatus;
        result = resultJson;
        settledAt = now;
    }

    ShotDetails toDetails(int roundNumber, long stateVersion) {
        return new ShotDetails(id, kind, team, roundNumber, teamAttempt, status, acceptedStateVersion, stateVersion,
                acceptedAt, settledAt, result);
    }

    AcceptedCommand toCommand() {
        return new AcceptedCommand(id, status, HexFormat.of().formatHex(bodyHash));
    }
}

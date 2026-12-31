package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.match.EndReason;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchPlayer;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "match")
class MatchEntity {

    @Id
    private UUID id;
    @Column(name = "room_id", nullable = false)
    private UUID roomId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MatchPhase status;
    @Column(name = "ruleset_version", nullable = false)
    private String rulesetVersion;
    @Column(name = "physics_version", nullable = false)
    private String physicsVersion;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "physics_config", nullable = false)
    private String physicsConfig;
    @Enumerated(EnumType.STRING)
    @Column(name = "starter_team", nullable = false)
    private Team starterTeam;
    @Enumerated(EnumType.STRING)
    @Column(name = "current_team", nullable = false)
    private Team currentTeam;
    @Column(name = "round_no", nullable = false)
    private short roundNo;
    @Column(name = "state_version", nullable = false)
    private long stateVersion;
    @Column(name = "event_seq", nullable = false)
    private long eventSeq;
    @Column(name = "deadline_at")
    private Instant deadlineAt;
    @Enumerated(EnumType.STRING)
    @Column(name = "winner_team")
    private Team winnerTeam;
    @Enumerated(EnumType.STRING)
    @Column(name = "end_reason")
    private EndReason endReason;
    @Column(name = "ended_at")
    private Instant endedAt;
    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    protected MatchEntity() {
        // Required by JPA.
    }

    MatchEntity(Match match, String physicsJson) {
        id = match.id();
        roomId = match.roomId();
        status = match.state().phase();
        rulesetVersion = match.rulesetVersion();
        physicsVersion = match.physics().version();
        physicsConfig = physicsJson;
        starterTeam = match.starter();
        currentTeam = match.state().round().turn();
        roundNo = (short) match.state().round().number();
        stateVersion = match.stateVersion();
        eventSeq = match.lastEventSeq();
        deadlineAt = match.deadlineAt().orElse(null);
        startedAt = match.startedAt();
    }

    Match toDomain(PhysicsConfig physics, List<MatchPlayer> players, MatchState state) {
        return new Match(id, roomId, rulesetVersion, physics, players, starterTeam, state, stateVersion, eventSeq,
                Optional.ofNullable(deadlineAt), startedAt);
    }

    long stateVersion() {
        return stateVersion;
    }

    String physicsConfig() {
        return physicsConfig;
    }
}

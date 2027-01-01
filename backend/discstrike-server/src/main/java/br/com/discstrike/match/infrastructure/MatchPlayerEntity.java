package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.domain.Attendance;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchPlayer;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** The order in the team and the role keep the database defaults, the only values of 1 x 1. */
@Entity
@Table(name = "match_player")
class MatchPlayerEntity {

    @Id
    private UUID id;
    @Column(name = "match_id", nullable = false)
    private UUID matchId;
    @Column(name = "player_id", nullable = false)
    private UUID playerId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Team team;
    @Column(name = "joined_at", nullable = false)
    private Instant joinedAt;
    @Column(name = "resigned_at")
    private Instant resignedAt;
    @Column(name = "disconnected_at")
    private Instant disconnectedAt;

    protected MatchPlayerEntity() {
        // Required by JPA.
    }

    MatchPlayerEntity(Match match, MatchPlayer player) {
        id = UUID.randomUUID();
        matchId = match.id();
        playerId = player.playerId();
        team = player.team();
        joinedAt = match.startedAt();
    }

    MatchPlayer toDomain() {
        return new MatchPlayer(playerId, team);
    }

    Team team() {
        return team;
    }

    Instant resignedAt() {
        return resignedAt;
    }

    Instant disconnectedAt() {
        return disconnectedAt;
    }

    void update(Attendance attendance) {
        resignedAt = attendance.resignedAt().get(team);
        disconnectedAt = attendance.disconnectedAt().get(team);
    }
}

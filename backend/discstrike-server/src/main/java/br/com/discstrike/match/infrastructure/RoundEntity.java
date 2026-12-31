package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.match.RoundState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A new round keeps the database defaults: in progress, no points, no tie-break and nobody ready for the next. */
@Entity
@Table(name = "round")
class RoundEntity {

    @Id
    private UUID id;
    @Column(name = "match_id", nullable = false)
    private UUID matchId;
    @Column(nullable = false)
    private short number;
    @Enumerated(EnumType.STRING)
    @Column(name = "starter_team", nullable = false)
    private Team starterTeam;
    @Enumerated(EnumType.STRING)
    @Column(name = "red_side", nullable = false)
    private Side redSide;
    @Column(name = "regular_limit", nullable = false)
    private short regularLimit;
    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    protected RoundEntity() {
        // Required by JPA.
    }

    RoundEntity(UUID matchId, RoundState round, Instant startedAt) {
        id = UUID.randomUUID();
        this.matchId = matchId;
        number = (short) round.number();
        starterTeam = round.starter();
        redSide = round.redSide();
        regularLimit = (short) round.shotLimit();
        this.startedAt = startedAt;
    }
}

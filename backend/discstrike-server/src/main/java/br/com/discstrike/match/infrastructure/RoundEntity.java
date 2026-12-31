package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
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
import java.util.Set;
import java.util.UUID;

/** Score and situation of a round, for queries; the official state is in the checkpoint. */
@Entity
@Table(name = "round")
class RoundEntity {

    private static final String IN_PROGRESS = "IN_PROGRESS";
    private static final String FINISHED = "FINISHED";
    private static final String ABANDONED = "ABANDONED";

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
    @Column(nullable = false)
    private String status;
    @Column(name = "red_score", nullable = false)
    private short redScore;
    @Column(name = "blue_score", nullable = false)
    private short blueScore;
    @Enumerated(EnumType.STRING)
    @Column(name = "winner_team")
    private Team winnerTeam;
    @Column(name = "regular_limit", nullable = false)
    private short regularLimit;
    @Column(name = "extra_pairs", nullable = false)
    private short extraPairs;
    @Column(name = "red_next_ready", nullable = false)
    private boolean redNextReady;
    @Column(name = "blue_next_ready", nullable = false)
    private boolean blueNextReady;
    @Column(name = "started_at", nullable = false)
    private Instant startedAt;
    @Column(name = "ended_at")
    private Instant endedAt;

    protected RoundEntity() {
        // Required by JPA.
    }

    RoundEntity(UUID matchId, RoundState round, Instant startedAt) {
        id = UUID.randomUUID();
        this.matchId = matchId;
        number = (short) round.number();
        starterTeam = round.starter();
        redSide = round.redSide();
        status = IN_PROGRESS;
        regularLimit = (short) round.shotLimit();
        this.startedAt = startedAt;
    }

    /**
     * Follows the match until the round ends; what comes later in the match does not change it.
     *
     * @param decided whether the round ended now with a winner, even if the match was abandoned right after it
     */
    void update(MatchState match, boolean decided, Instant now) {
        if (endedAt != null) {
            return;
        }
        RoundState round = match.round();
        redScore = (short) round.score().red();
        blueScore = (short) round.score().blue();
        extraPairs = (short) (round.shotLimit() - regularLimit);
        if (decided) {
            status = FINISHED;
            winnerTeam = round.score().leader().orElseThrow();
            endedAt = now;
        } else if (match.phase() == MatchPhase.ABANDONED) {
            status = ABANDONED;
            endedAt = now;
        }
    }

    /** Teams ready for the round after this one. */
    void markReady(Set<Team> teams) {
        redNextReady = teams.contains(Team.RED);
        blueNextReady = teams.contains(Team.BLUE);
    }

    boolean isReady(Team team) {
        return team == Team.RED ? redNextReady : blueNextReady;
    }
}

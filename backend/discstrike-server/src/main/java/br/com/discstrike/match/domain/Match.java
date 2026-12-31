package br.com.discstrike.match.domain;

import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.match.RoundState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Match with everything frozen at its start: players, rules and physics.
 *
 * @param starter team drawn to start the first round
 * @param stateVersion grows with every official change
 * @param lastEventSeq sequence of the latest durable event
 * @param deadlineAt present while someone has to act
 */
public record Match(
        UUID id,
        UUID roomId,
        String rulesetVersion,
        PhysicsConfig physics,
        List<MatchPlayer> players,
        Team starter,
        MatchState state,
        long stateVersion,
        long lastEventSeq,
        Optional<Instant> deadlineAt,
        Instant startedAt) {

    public static final Duration TURN_TIME = Duration.ofSeconds(45);

    public Match {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(roomId, "roomId");
        Objects.requireNonNull(rulesetVersion, "rulesetVersion");
        Objects.requireNonNull(physics, "physics");
        Objects.requireNonNull(starter, "starter");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(deadlineAt, "deadlineAt");
        Objects.requireNonNull(startedAt, "startedAt");
        players = List.copyOf(players);
        if (players.size() != Team.values().length
                || players.stream().map(MatchPlayer::team).distinct().count() != players.size()
                || players.stream().map(MatchPlayer::playerId).distinct().count() != players.size()) {
            throw new IllegalArgumentException("A match needs one different player per team");
        }
    }

    /** @param initial first state given by the engine for the drawn team */
    public static MatchTransition start(
            UUID id, UUID roomId, String rulesetVersion, PhysicsConfig physics, List<MatchPlayer> players,
            MatchState initial, Instant now) {
        RoundState round = initial.round();
        Instant deadline = now.plus(TURN_TIME);
        Match match = new Match(id, roomId, rulesetVersion, physics, players, round.starter(), initial, 0, 3,
                Optional.of(deadline), now);
        return new MatchTransition(match, List.of(
                new MatchEvent.MatchStarted(match),
                new MatchEvent.RoundStarted(round.number(), round.redSide(), round.starter()),
                new MatchEvent.TurnStarted(round.turn(), match.playerOf(round.turn()), deadline, round.shotLimit())));
    }

    private UUID playerOf(Team team) {
        return players.stream().filter(player -> player.team() == team).findFirst().orElseThrow().playerId();
    }
}

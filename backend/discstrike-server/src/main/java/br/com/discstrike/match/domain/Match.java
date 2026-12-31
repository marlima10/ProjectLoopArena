package br.com.discstrike.match.domain;

import br.com.discstrike.engine.match.LaunchOutcome;
import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.match.RoundState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.LaunchRejection;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Match with everything frozen at its start: players, rules and physics.
 *
 * @param starter team drawn to start the first round
 * @param stateVersion grows with every official change
 * @param lastEventSeq sequence of the latest durable event
 * @param deadlineAt present while someone has to act, which are the {@link #TIMED_PHASES}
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
    public static final Set<MatchPhase> TIMED_PHASES = Set.of(MatchPhase.AIMING, MatchPhase.ROUND_INTERVAL);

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
        if (deadlineAt.isPresent() != TIMED_PHASES.contains(state.phase())) {
            throw new IllegalArgumentException("Phase " + state.phase() + " does not match deadline " + deadlineAt);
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
                new MatchEvent.TurnStarted(round.turn(), match.playerOf(round.turn()), deadline, round.shotLimit())),
                now);
    }

    /** Next official state: one version ahead, with its events numbered after the latest one. */
    public MatchTransition advance(
            MatchState next, Optional<Instant> nextDeadline, List<MatchEvent> events, Instant now) {
        Match advanced = new Match(id, roomId, rulesetVersion, physics, players, starter, next, stateVersion + 1,
                lastEventSeq + events.size(), nextDeadline, startedAt);
        return new MatchTransition(advanced, events, now);
    }

    /**
     * Accepts the launch of a team, whose disc starts to be simulated and has no deadline.
     *
     * @param engine with the physics and rules frozen in this match
     * @throws ShotRefusedException if the launch is not allowed now or is not legal
     */
    public AcceptedLaunch launch(
            LaunchRequest request, Team team, UUID shotId, UUID discId, MatchEngine engine, Instant now) {
        Optional<ShotRefusal> refusal = refusalOf(request, team, now);
        if (refusal.isPresent()) {
            throw refused(refusal.get());
        }
        MatchState launched = switch (engine.launch(state, request.toCommand(discId, team))) {
            case LaunchOutcome.Accepted(MatchState next) -> next;
            case LaunchOutcome.Rejected(LaunchRejection reason) -> throw refused(refusalOf(reason));
        };
        int attempt = launched.round().shotsUsed().of(team);
        MatchTransition transition = advance(launched, Optional.empty(),
                List.of(new MatchEvent.ShotStarted(shotId, team, attempt)), now);
        Shot shot = new Shot(shotId, id, launched.round().number(), playerOf(team), team, attempt, request,
                transition.match().stateVersion(), now);
        return new AcceptedLaunch(shot, transition);
    }

    public ShotRefusedException refused(ShotRefusal refusal) {
        return new ShotRefusedException(refusal, stateVersion);
    }

    public Optional<MatchDeadline> deadline() {
        return deadlineAt.map(instant -> new MatchDeadline(id, state.phase(), stateVersion, instant));
    }

    /** Whether this deadline is still the current one and is over. The deadline itself is already too late. */
    public boolean isExpired(MatchDeadline deadline, Instant now) {
        return deadline().filter(deadline::equals).isPresent() && !now.isBefore(deadline.at());
    }

    public UUID playerOf(Team team) {
        return players.stream().filter(player -> player.team() == team).findFirst().orElseThrow().playerId();
    }

    public Optional<Team> teamOf(UUID playerId) {
        return players.stream().filter(player -> player.playerId().equals(playerId)).findFirst()
                .map(MatchPlayer::team);
    }

    /** In the order of docs/API_REST.md: round, turn, phase, version, deadline and precision. */
    private Optional<ShotRefusal> refusalOf(LaunchRequest request, Team team, Instant now) {
        MatchPhase phase = state.phase();
        if (phase != MatchPhase.AIMING && phase != MatchPhase.SIMULATING) {
            return Optional.of(ShotRefusal.MATCH_NOT_AIMING);
        }
        if (team != state.round().turn()) {
            return Optional.of(ShotRefusal.WRONG_TURN);
        }
        if (phase != MatchPhase.AIMING) {
            return Optional.of(ShotRefusal.MATCH_NOT_AIMING);
        }
        if (request.expectedStateVersion() != stateVersion) {
            return Optional.of(ShotRefusal.STALE_MATCH_STATE);
        }
        if (isExpired(deadline().orElseThrow(), now)) {
            return Optional.of(ShotRefusal.DEADLINE_EXPIRED);
        }
        return request.isTooPrecise() ? Optional.of(ShotRefusal.INVALID_PARAMETER) : Optional.empty();
    }

    private static ShotRefusal refusalOf(LaunchRejection rejection) {
        return switch (rejection) {
            case MATCH_NOT_AIMING -> ShotRefusal.MATCH_NOT_AIMING;
            case WRONG_TURN -> ShotRefusal.WRONG_TURN;
            case INVALID_PARAMETER -> ShotRefusal.INVALID_PARAMETER;
            case INVALID_POSITION -> ShotRefusal.INVALID_POSITION;
            case DISC_OVERLAP -> ShotRefusal.DISC_OVERLAP;
        };
    }
}

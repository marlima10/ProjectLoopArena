package br.com.discstrike.match.domain;

import br.com.discstrike.engine.match.LaunchOutcome;
import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.match.RoundState;
import br.com.discstrike.engine.match.ShotOutcome;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.physics.ShotMetrics;
import br.com.discstrike.engine.physics.ShotSimulation;
import br.com.discstrike.engine.rules.LaunchRejection;
import br.com.discstrike.engine.rules.MatchRules;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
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
    public static final Duration INTERVAL_TIME = Duration.ofSeconds(60);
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
     * @throws MatchRefusedException if the launch is not allowed now or is not legal
     */
    public AcceptedLaunch launch(
            LaunchRequest request, Team team, UUID shotId, UUID discId, MatchEngine engine, Instant now) {
        Optional<MatchRefusal> refusal = refusalOf(request, team, now);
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

    /**
     * Applies the finished simulation of the shot in progress. A shot that did not come to rest is voided, without a
     * result (ADR 019).
     *
     * @param simulation created from this same state
     * @param departure ends the match after this shot, unless the shot itself already ends it
     */
    public ShotSettlement settle(
            UUID shotId, ShotSimulation simulation, Optional<Departure> departure, MatchRules rules, Instant now) {
        RoundState round = state.round();
        return switch (engine(rules).settle(state, simulation)) {
            case ShotOutcome.Settled(MatchState next, List<UUID> removedDiscIds, ShotMetrics metrics) -> {
                ShotResult result =
                        new ShotResult(next.round().discs(), next.round().score(), removedDiscIds, metrics);
                yield new ShotSettlement(shotId, Optional.of(result),
                        follow(next, new MatchEvent.ShotSettled(shotId, result), departure, rules, now));
            }
            case ShotOutcome.Voided(MatchState next) -> {
                MatchEvent voided = new MatchEvent.ShotVoided(
                        shotId, round.turn(), round.shotsUsed().of(round.turn()), next.round().discs());
                yield new ShotSettlement(shotId, Optional.empty(), follow(next, voided, departure, rules, now));
            }
        };
    }

    /** The launch clock ran out: the attempt is lost and no disc is created. */
    public ExpiredTurn expireTurn(UUID shotId, MatchRules rules, Instant now) {
        RoundState round = state.round();
        Team team = round.turn();
        MatchState next = engine(rules).timeout(state);
        int attempt = next.round().shotsUsed().of(team);
        return new ExpiredTurn(shotId, round.number(), team, attempt,
                follow(next, new MatchEvent.TurnExpired(team, attempt), Optional.empty(), rules, now));
    }

    /**
     * Marks a team as ready during the interval. The next round starts when both are.
     *
     * @param roundNumber round that ended, as seen by the player
     * @throws MatchRefusedException if that interval is not open
     */
    public MatchTransition markReady(Team team, int roundNumber, MatchRules rules, Instant now) {
        readyRefusal(roundNumber, now).ifPresent(refusal -> {
            throw refused(refusal);
        });
        Set<Team> readyTeams = EnumSet.of(team);
        readyTeams.addAll(state.readyTeams());
        MatchEvent ready = new MatchEvent.RoundReadyChanged(roundNumber, readyTeams);
        MatchState next = engine(rules).markReady(state, team);
        return next.phase() == MatchPhase.ROUND_INTERVAL
                ? advance(next, deadlineAt, List.of(ready), now)
                : startRound(next, List.of(ready), now);
    }

    /** The interval is over. */
    public MatchTransition startNextRound(MatchRules rules, Instant now) {
        return startRound(engine(rules).startNextRound(state), List.of(), now);
    }

    /** Ends the match now. A shot being simulated has to be settled first. */
    public MatchTransition end(Departure departure, MatchRules rules, Instant now) {
        MatchState ended = departure.apply(engine(rules), state);
        return advance(ended, Optional.empty(), List.of(matchFinished(ended)), now);
    }

    public boolean isOver() {
        return state.endReason().isPresent();
    }

    /**
     * Whether this is still the state a simulation started from.
     *
     * @param simulated match given to the simulation
     */
    public boolean isStillSimulating(Match simulated) {
        return id.equals(simulated.id) && stateVersion == simulated.stateVersion
                && state.phase() == MatchPhase.SIMULATING
                && launchedDiscId().equals(simulated.launchedDiscId());
    }

    /**
     * Engine with the physics and rules frozen in this match.
     *
     * @throws IllegalStateException if these are not the rules of the match
     */
    public MatchEngine engine(MatchRules rules) {
        if (!rulesetVersion.equals(rules.version())) {
            throw new IllegalStateException("Match %s needs the rules %s".formatted(id, rulesetVersion));
        }
        return new MatchEngine(physics, rules);
    }

    public MatchRefusedException refused(MatchRefusal refusal) {
        return new MatchRefusedException(refusal, stateVersion);
    }

    public Optional<MatchDeadline> deadline() {
        return deadlineAt.map(instant -> new MatchDeadline(id, state.phase(), stateVersion, instant));
    }

    /** Whether this deadline is still the current one and is over. The deadline itself is already too late. */
    public boolean isExpired(MatchDeadline deadline, Instant now) {
        return deadline().filter(deadline::equals).isPresent() && !now.isBefore(deadline.at());
    }

    public boolean hasDeadlineBefore(Instant instant) {
        return deadlineAt.filter(deadline -> deadline.isBefore(instant)).isPresent();
    }

    public UUID playerOf(Team team) {
        return players.stream().filter(player -> player.team() == team).findFirst().orElseThrow().playerId();
    }

    public Optional<Team> teamOf(UUID playerId) {
        return players.stream().filter(player -> player.playerId().equals(playerId)).findFirst()
                .map(MatchPlayer::team);
    }

    /** Adds to the end of an attempt what comes after it: another turn, the interval or the end of the match. */
    private MatchTransition follow(
            MatchState next, MatchEvent attemptEnd, Optional<Departure> departure, MatchRules rules, Instant now) {
        RoundState round = next.round();
        List<MatchEvent> events = new ArrayList<>();
        events.add(attemptEnd);
        if (departure.isPresent() && next.endReason().isEmpty()) {
            if (next.phase() == MatchPhase.ROUND_INTERVAL) {
                events.add(roundFinished(next, Optional.empty()));
            }
            MatchState ended = departure.get().apply(engine(rules), next);
            events.add(matchFinished(ended));
            return advance(ended, Optional.empty(), events, now);
        }
        Optional<Instant> deadline = switch (next.phase()) {
            case AIMING -> {
                Instant turnEndsAt = now.plus(TURN_TIME);
                if (round.shotLimit() > state.round().shotLimit()) {
                    events.add(new MatchEvent.TieBreakStarted(
                            round.shotLimit() - rules.regularShotsPerTeam(), round.shotLimit(), round.starter()));
                }
                events.add(new MatchEvent.TurnStarted(
                        round.turn(), playerOf(round.turn()), turnEndsAt, round.shotLimit()));
                yield Optional.of(turnEndsAt);
            }
            case ROUND_INTERVAL -> {
                Optional<Instant> intervalEndsAt = Optional.of(now.plus(INTERVAL_TIME));
                events.add(roundFinished(next, intervalEndsAt));
                yield intervalEndsAt;
            }
            case FINISHED -> {
                events.add(roundFinished(next, Optional.empty()));
                events.add(matchFinished(next));
                yield Optional.empty();
            }
            case ABANDONED -> {
                events.add(matchFinished(next));
                yield Optional.empty();
            }
            case SIMULATING -> throw new IllegalStateException("The attempt is not over");
        };
        return advance(next, deadline, events, now);
    }

    /** @param before what happened in this same change before the round started */
    private MatchTransition startRound(MatchState next, List<MatchEvent> before, Instant now) {
        RoundState round = next.round();
        Instant turnEndsAt = now.plus(TURN_TIME);
        List<MatchEvent> events = new ArrayList<>(before);
        events.add(new MatchEvent.RoundStarted(round.number(), round.redSide(), round.starter()));
        events.add(new MatchEvent.TurnStarted(
                round.turn(), playerOf(round.turn()), turnEndsAt, round.shotLimit()));
        return advance(next, Optional.of(turnEndsAt), events, now);
    }

    private static MatchEvent roundFinished(MatchState state, Optional<Instant> intervalEndsAt) {
        RoundState round = state.round();
        return new MatchEvent.RoundFinished(
                round.score().leader().orElseThrow(), round.score(), state.roundWins(), intervalEndsAt);
    }

    private static MatchEvent matchFinished(MatchState state) {
        return new MatchEvent.MatchFinished(state.winner(), state.endReason().orElseThrow(), state.roundWins());
    }

    private Optional<UUID> launchedDiscId() {
        return state.round().launchedDisc().map(DiscState::id);
    }

    /** In the order of docs/API_REST.md: round, turn, phase, version, deadline and precision. */
    private Optional<MatchRefusal> refusalOf(LaunchRequest request, Team team, Instant now) {
        MatchPhase phase = state.phase();
        if (phase != MatchPhase.AIMING && phase != MatchPhase.SIMULATING) {
            return Optional.of(MatchRefusal.MATCH_NOT_AIMING);
        }
        if (team != state.round().turn()) {
            return Optional.of(MatchRefusal.WRONG_TURN);
        }
        if (phase != MatchPhase.AIMING) {
            return Optional.of(MatchRefusal.MATCH_NOT_AIMING);
        }
        if (request.expectedStateVersion() != stateVersion) {
            return Optional.of(MatchRefusal.STALE_MATCH_STATE);
        }
        if (isExpired(deadline().orElseThrow(), now)) {
            return Optional.of(MatchRefusal.DEADLINE_EXPIRED);
        }
        return request.isTooPrecise() ? Optional.of(MatchRefusal.INVALID_PARAMETER) : Optional.empty();
    }

    private Optional<MatchRefusal> readyRefusal(int roundNumber, Instant now) {
        if (state.phase() != MatchPhase.ROUND_INTERVAL) {
            return Optional.of(MatchRefusal.MATCH_NOT_IN_INTERVAL);
        }
        if (roundNumber != state.round().number()) {
            return Optional.of(MatchRefusal.STALE_MATCH_STATE);
        }
        return isExpired(deadline().orElseThrow(), now)
                ? Optional.of(MatchRefusal.DEADLINE_EXPIRED)
                : Optional.empty();
    }

    private static MatchRefusal refusalOf(LaunchRejection rejection) {
        return switch (rejection) {
            case MATCH_NOT_AIMING -> MatchRefusal.MATCH_NOT_AIMING;
            case WRONG_TURN -> MatchRefusal.WRONG_TURN;
            case INVALID_PARAMETER -> MatchRefusal.INVALID_PARAMETER;
            case INVALID_POSITION -> MatchRefusal.INVALID_POSITION;
            case DISC_OVERLAP -> MatchRefusal.DISC_OVERLAP;
        };
    }
}

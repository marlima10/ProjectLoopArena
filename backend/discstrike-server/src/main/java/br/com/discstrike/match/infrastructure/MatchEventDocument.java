package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.match.EndReason;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.application.MatchView;
import br.com.discstrike.match.domain.MatchEvent;
import br.com.discstrike.match.domain.ShotResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Type and payload of a durable event, as in docs/WEBSOCKET.md, in public units.
 *
 * @param payload object written as JSON
 */
record MatchEventDocument(String type, Object payload) {

    static final String MATCH_STARTED = "MATCH_STARTED";

    /** The only reason to void a shot (ADR 019). */
    private static final String VOID_REASON = EndReason.PHYSICS_FAILURE.name();

    /** The only reason to lose a turn without a launch. */
    private static final String EXPIRATION_REASON = "TIMEOUT";

    record ShotSettled(
            UUID shotId, List<MatchSnapshot.Disc> discs, MatchSnapshot.Tally score, List<UUID> removedDiscIds,
            ShotResultDocument.Metrics metrics) {}

    record ShotVoided(UUID shotId, Team team, int attempt, String reason, List<MatchSnapshot.Disc> discs) {}

    record TurnExpired(Team team, int attempt, String reason) {}

    record RoundReadyChanged(int roundNumber, MatchProgress.Ready roundReady) {}

    record RoundFinished(
            Team winnerTeam, MatchSnapshot.Tally score, MatchSnapshot.Tally roundWins, Instant intervalEndsAt) {}

    record MatchFinished(Team winnerTeam, EndReason endReason, MatchSnapshot.Tally roundWins) {}

    static MatchEventDocument of(MatchEvent event) {
        return switch (event) {
            case MatchEvent.MatchStarted(var initial) -> new MatchEventDocument(
                    MATCH_STARTED, MatchSnapshot.of(
                            new MatchView(initial, Optional.empty()), Map.of(), initial.startedAt()));
            case MatchEvent.RoundStarted round -> new MatchEventDocument("ROUND_STARTED", round);
            case MatchEvent.TurnStarted turn -> new MatchEventDocument("TURN_STARTED", turn);
            case MatchEvent.ShotStarted shot -> new MatchEventDocument("SHOT_STARTED", shot);
            case MatchEvent.ShotSettled(var shotId, var result) -> new MatchEventDocument(
                    "SHOT_SETTLED", settled(shotId, result));
            case MatchEvent.ShotVoided(var shotId, var team, var attempt, var discs) -> new MatchEventDocument(
                    "SHOT_VOIDED",
                    new ShotVoided(shotId, team, attempt, VOID_REASON, MatchSnapshot.Disc.listOf(discs)));
            case MatchEvent.TurnExpired(var team, var attempt) -> new MatchEventDocument(
                    "TURN_EXPIRED", new TurnExpired(team, attempt, EXPIRATION_REASON));
            case MatchEvent.RoundReadyChanged(var number, var readyTeams) -> new MatchEventDocument(
                    "ROUND_READY_CHANGED", new RoundReadyChanged(number, MatchProgress.Ready.of(readyTeams)));
            case MatchEvent.TieBreakStarted tieBreak -> new MatchEventDocument("TIE_BREAK_STARTED", tieBreak);
            case MatchEvent.RoundFinished(var winner, var score, var roundWins, var intervalEndsAt) ->
                    new MatchEventDocument("ROUND_FINISHED", new RoundFinished(winner, MatchSnapshot.Tally.of(score),
                            MatchSnapshot.Tally.of(roundWins), intervalEndsAt.orElse(null)));
            case MatchEvent.MatchFinished(var winner, var reason, var roundWins) -> new MatchEventDocument(
                    "MATCH_FINISHED",
                    new MatchFinished(winner.orElse(null), reason, MatchSnapshot.Tally.of(roundWins)));
        };
    }

    private static ShotSettled settled(UUID shotId, ShotResult result) {
        return new ShotSettled(shotId, MatchSnapshot.Disc.listOf(result.discs()),
                MatchSnapshot.Tally.of(result.score()), result.removedDiscIds(),
                ShotResultDocument.Metrics.of(result));
    }
}

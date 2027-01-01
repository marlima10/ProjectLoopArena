package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.geometry.Units;
import br.com.discstrike.engine.match.EndReason;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.match.RoundState;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.match.application.MatchView;
import br.com.discstrike.match.application.ShotFrame;
import br.com.discstrike.match.domain.Match;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Public state of a match, in mm and degrees, for the REST API and for MATCH_STARTED.
 *
 * @param shotId shot being simulated; null otherwise
 * @param frameSeq latest frame of that shot, whose positions are in {@code discs}; null without one
 * @param roundReady null outside the interval
 * @param deadlineAt null when nobody has to act
 * @param winnerTeam null while playing or when nobody won
 * @param endReason null while playing
 * @param discs current table; null during a simulation without a frame, because the positions are not known
 * @param simulation null unless a shot waits for its result
 */
record MatchSnapshot(
        UUID matchId, String rulesetVersion, String physicsVersion, long stateVersion, long lastEventSeq,
        UUID shotId, Long frameSeq, MatchPhase phase, int roundNumber, Team turnTeam, Side redSide,
        Tally shotsUsed, int shotLimitPerTeam, Tally score, Tally roundWins,
        MatchProgress.Ready roundReady, Instant serverTime, Instant deadlineAt, Team winnerTeam, EndReason endReason,
        List<Player> players, List<Disc> discs, Simulation simulation) {

    record Tally(@JsonProperty("RED") int red, @JsonProperty("BLUE") int blue) {

        static Tally of(TeamTally tally) {
            return new Tally(tally.red(), tally.blue());
        }
    }

    /** The name is left out of stored events, because the player can change it. */
    record Player(UUID playerId, @JsonInclude(JsonInclude.Include.NON_NULL) String displayName, Team team) {}

    record Disc(
            UUID id, Team team, double xMm, double yMm, double vxMmPerSec, double vyMmPerSec, double angleDeg,
            double spinDegPerSec) {

        static List<Disc> listOf(List<DiscState> discs) {
            return discs.stream().map(Disc::of).toList();
        }

        static Disc of(DiscState disc) {
            return new Disc(disc.id(), disc.team(), Units.cmToMm(disc.x()), Units.cmToMm(disc.y()),
                    Units.cmToMm(disc.vx()), Units.cmToMm(disc.vy()), Units.radiansToDegrees(disc.theta()),
                    Units.radiansToDegrees(disc.omega()));
        }
    }

    /** What is known of the shot in progress: how it is going and the table it started from. */
    record Simulation(MatchView.SimulationStatus status, Checkpoint checkpoint) {}

    /**
     * State stored when the shot was accepted. These are not the current positions.
     *
     * @param discs resting discs and, in the last place, the launched one, with its initial position and speed
     */
    record Checkpoint(long stateVersion, long lastEventSeq, Instant createdAt, List<Disc> discs) {

        private static Checkpoint of(Match match, Instant createdAt) {
            RoundState round = match.state().round();
            List<DiscState> discs = Stream.concat(round.discs().stream(), round.launchedDisc().stream()).toList();
            return new Checkpoint(match.stateVersion(), match.lastEventSeq(), createdAt, Disc.listOf(discs));
        }
    }

    static MatchSnapshot of(MatchView view, Map<UUID, String> names, Instant serverTime) {
        Match match = view.match();
        MatchState state = match.state();
        RoundState round = state.round();
        boolean simulating = state.phase() == MatchPhase.SIMULATING;
        List<Player> players = match.players().stream()
                .map(player -> new Player(player.playerId(), names.get(player.playerId()), player.team()))
                .toList();
        Optional<ShotFrame> frame = view.simulation().flatMap(MatchView.Simulation::latestFrame);
        List<DiscState> discs = simulating ? frame.map(ShotFrame::discs).orElse(null) : round.discs();
        return new MatchSnapshot(match.id(), match.rulesetVersion(), match.physics().version(), match.stateVersion(),
                match.lastEventSeq(), view.simulation().map(MatchView.Simulation::shotId).orElse(null),
                frame.map(ShotFrame::frameSeq).orElse(null),
                state.phase(), round.number(), round.turn(), round.redSide(), Tally.of(round.shotsUsed()),
                round.shotLimit(), Tally.of(round.score()), Tally.of(state.roundWins()),
                state.phase() == MatchPhase.ROUND_INTERVAL ? MatchProgress.Ready.of(state.readyTeams()) : null,
                serverTime, match.deadlineAt().orElse(null), state.winner().orElse(null),
                state.endReason().orElse(null), players, discs == null ? null : Disc.listOf(discs),
                view.simulation().map(simulation -> new Simulation(
                        simulation.status(), Checkpoint.of(match, simulation.acceptedAt()))).orElse(null));
    }
}

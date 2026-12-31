package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.geometry.Units;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.match.RoundState;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.model.TeamTally;
import br.com.discstrike.match.domain.Match;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Public state of a match, in mm and degrees, for the REST API and for MATCH_STARTED.
 *
 * @param shotId shot being simulated, with its latest {@code frameSeq}; null otherwise
 * @param deadlineAt null when nobody has to act
 */
record MatchSnapshot(
        UUID matchId, String rulesetVersion, String physicsVersion, long stateVersion, long lastEventSeq,
        UUID shotId, Long frameSeq, MatchPhase phase, int roundNumber, Team turnTeam, Side redSide,
        Tally shotsUsed, int shotLimitPerTeam, Tally score, Tally roundWins, Instant serverTime, Instant deadlineAt,
        List<Player> players, List<Disc> discs) {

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

    static MatchSnapshot of(Match match, Map<UUID, String> names, Instant serverTime) {
        RoundState round = match.state().round();
        List<Player> players = match.players().stream()
                .map(player -> new Player(player.playerId(), names.get(player.playerId()), player.team()))
                .toList();
        return new MatchSnapshot(match.id(), match.rulesetVersion(), match.physics().version(), match.stateVersion(),
                match.lastEventSeq(), null, null, match.state().phase(), round.number(), round.turn(),
                round.redSide(), Tally.of(round.shotsUsed()), round.shotLimit(), Tally.of(round.score()),
                Tally.of(match.state().roundWins()), serverTime, match.deadlineAt().orElse(null), players,
                Disc.listOf(round.discs()));
    }
}

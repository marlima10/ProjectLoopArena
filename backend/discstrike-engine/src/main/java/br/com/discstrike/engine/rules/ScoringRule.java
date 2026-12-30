package br.com.discstrike.engine.rules;

import br.com.discstrike.engine.geometry.ScoringRing;
import br.com.discstrike.engine.geometry.TableGeometry;
import br.com.discstrike.engine.model.DiscState;
import br.com.discstrike.engine.model.Side;
import br.com.discstrike.engine.model.TeamTally;
import java.util.List;

/** Scores resting discs and removes the ones that ended in the opponent's launch zone. */
public final class ScoringRule {

    private final TableGeometry table;

    public ScoringRule(TableGeometry table) {
        this.table = table;
    }

    /** Points of the most valuable ring touched on the opponent's target, or zero. */
    public int points(DiscState disc, Side redSide) {
        double dx = disc.x() - table.targetX(opponentSide(disc, redSide));
        double dy = disc.y() - table.targetY();
        double nearestEdge = Math.sqrt(dx * dx + dy * dy) - table.discRadius();
        for (ScoringRing ring : table.rings()) {
            if (nearestEdge <= ring.radius()) {
                return ring.points();
            }
        }
        return 0;
    }

    public TeamTally score(List<DiscState> discs, Side redSide) {
        TeamTally score = TeamTally.ZERO;
        for (DiscState disc : discs) {
            score = score.plus(disc.team(), points(disc, redSide));
        }
        return score;
    }

    public boolean mustBeRemoved(DiscState disc, Side redSide) {
        return table.isCentreInLaunchZone(disc.x(), opponentSide(disc, redSide));
    }

    private static Side opponentSide(DiscState disc, Side redSide) {
        return disc.team().opponent().side(redSide);
    }
}

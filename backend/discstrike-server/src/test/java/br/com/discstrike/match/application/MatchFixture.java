package br.com.discstrike.match.application;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.match.MatchState;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchEvent;
import br.com.discstrike.match.domain.MatchPlayer;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Matches and a simple valid transition. What an expired deadline really does belongs to task 4.4. */
final class MatchFixture {

    static final MatchEngine ENGINE = new MatchEngine(PhysicsConfig.java1(), MatchRules.digital03());

    private MatchFixture() {}

    static Match started(UUID id, Instant now) {
        List<MatchPlayer> players =
                List.of(new MatchPlayer(new UUID(1, 1), Team.RED), new MatchPlayer(new UUID(1, 2), Team.BLUE));
        return Match.start(id, new UUID(1, 0), "digital-0.3", PhysicsConfig.java1(), players,
                ENGINE.start(Team.RED), now).match();
    }

    static MatchTransition nextTurn(Match match, Instant now) {
        MatchState next = ENGINE.timeout(match.state());
        Instant deadline = now.plus(Match.TURN_TIME);
        Team turn = next.round().turn();
        return match.advance(next, Optional.of(deadline),
                List.of(new MatchEvent.TurnStarted(turn, match.playerOf(turn), deadline, next.round().shotLimit())),
                now);
    }
}

package br.com.discstrike.match.application;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.lobby.application.RoomService;
import br.com.discstrike.lobby.domain.Room;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchPlayer;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MatchService {

    private final RoomService rooms;
    private final MatchRepository matches;
    private final MatchEngine engine;
    private final MatchRules rules;
    private final PhysicsConfig physics;
    private final StarterDraw starterDraw;
    private final Clock clock;

    public MatchService(
            RoomService rooms, MatchRepository matches, MatchEngine engine, MatchRules rules, PhysicsConfig physics,
            StarterDraw starterDraw, Clock clock) {
        this.rooms = rooms;
        this.matches = matches;
        this.engine = engine;
        this.rules = rules;
        this.physics = physics;
        this.starterDraw = starterDraw;
        this.clock = clock;
    }

    /** The room and the match change together: if anything fails, the room stays open. */
    @Transactional
    public Match start(UUID roomId, UUID playerId) {
        Room room = rooms.startMatch(roomId, playerId);
        List<MatchPlayer> players = room.members().stream()
                .map(member -> new MatchPlayer(member.playerId(), member.seat() == 1 ? Team.RED : Team.BLUE))
                .toList();
        MatchTransition started = Match.start(UUID.randomUUID(), roomId, rules.version(), physics, players,
                engine.start(starterDraw.draw()), clock.instant());
        matches.create(started);
        return started.match();
    }
}

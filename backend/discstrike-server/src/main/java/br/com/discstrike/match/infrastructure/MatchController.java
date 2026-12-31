package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.MatchService;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchPlayer;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.shared.CurrentPlayerId;
import java.net.URI;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class MatchController {

    private final MatchService matches;
    private final PlayerService players;
    private final Clock clock;

    MatchController(MatchService matches, PlayerService players, Clock clock) {
        this.matches = matches;
        this.players = players;
        this.clock = clock;
    }

    @PostMapping("/rooms/{roomId}/start")
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<MatchSnapshot> start(@CurrentPlayerId UUID playerId, @PathVariable UUID roomId) {
        Match match = matches.start(roomId, playerId);
        return ResponseEntity.created(URI.create("/api/v1/matches/" + match.id())).body(snapshot(match));
    }

    private MatchSnapshot snapshot(Match match) {
        Map<UUID, String> names = players.displayNames(
                match.players().stream().map(MatchPlayer::playerId).collect(Collectors.toSet()));
        return MatchSnapshot.of(match, names, clock.instant());
    }
}

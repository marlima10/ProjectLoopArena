package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.AttendanceService;
import br.com.discstrike.match.application.MatchService;
import br.com.discstrike.match.application.RoundReadyService;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchPlayer;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.shared.CurrentPlayerId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

@RestController
@RequestMapping("/api/v1")
class MatchController {

    private final MatchService matches;
    private final RoundReadyService rounds;
    private final AttendanceService attendances;
    private final PlayerService players;
    private final Clock clock;

    MatchController(
            MatchService matches, RoundReadyService rounds, AttendanceService attendances, PlayerService players,
            Clock clock) {
        this.matches = matches;
        this.rounds = rounds;
        this.attendances = attendances;
        this.players = players;
        this.clock = clock;
    }

    /** @param roundNumber round that ended; a match has at most five */
    record RoundReadyRequest(
            @NotNull @Min(1) @Max(5) @JsonDeserialize(using = StrictNumbers.Whole.class) Long roundNumber) {}

    @PostMapping("/rooms/{roomId}/start")
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<MatchSnapshot> start(@CurrentPlayerId UUID playerId, @PathVariable UUID roomId) {
        Match match = matches.start(roomId, playerId);
        return ResponseEntity.created(URI.create("/api/v1/matches/" + match.id())).body(snapshot(match));
    }

    @PutMapping("/matches/{matchId}/round-ready")
    MatchProgress roundReady(
            @CurrentPlayerId UUID playerId, @PathVariable UUID matchId,
            @Valid @RequestBody RoundReadyRequest request) {
        return MatchProgress.of(rounds.ready(matchId, playerId, request.roundNumber().intValue()), clock.instant());
    }

    /** 202 while the last shot is simulated: the resignation is stored and takes effect after it. */
    @PostMapping("/matches/{matchId}/resign")
    ResponseEntity<MatchProgress> resign(@CurrentPlayerId UUID playerId, @PathVariable UUID matchId) {
        Match match = attendances.resign(matchId, playerId);
        return ResponseEntity.status(match.isOver() ? HttpStatus.OK : HttpStatus.ACCEPTED)
                .body(MatchProgress.of(match, clock.instant()));
    }

    private MatchSnapshot snapshot(Match match) {
        Map<UUID, String> names = players.displayNames(
                match.players().stream().map(MatchPlayer::playerId).collect(Collectors.toSet()));
        return MatchSnapshot.of(match, names, clock.instant());
    }
}

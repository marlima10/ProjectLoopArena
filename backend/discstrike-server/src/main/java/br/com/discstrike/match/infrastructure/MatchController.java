package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.match.EndReason;
import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.application.AttendanceService;
import br.com.discstrike.match.application.MatchQueryService;
import br.com.discstrike.match.application.MatchReadRepository.EventPage;
import br.com.discstrike.match.application.MatchReadRepository.HistoryPage;
import br.com.discstrike.match.application.MatchReadRepository.PlayedMatch;
import br.com.discstrike.match.application.MatchService;
import br.com.discstrike.match.application.MatchView;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1")
class MatchController {

    private final MatchService matches;
    private final RoundReadyService rounds;
    private final AttendanceService attendances;
    private final MatchQueryService queries;
    private final PlayerService players;
    private final Clock clock;
    private final JsonMapper json;

    MatchController(
            MatchService matches, RoundReadyService rounds, AttendanceService attendances, MatchQueryService queries,
            PlayerService players, Clock clock, JsonMapper json) {
        this.matches = matches;
        this.rounds = rounds;
        this.attendances = attendances;
        this.queries = queries;
        this.players = players;
        this.clock = clock;
        this.json = json;
    }

    /** @param roundNumber round that ended; a match has at most five */
    record RoundReadyRequest(
            @NotNull @Min(1) @Max(5) @JsonDeserialize(using = StrictNumbers.Whole.class) Long roundNumber) {}

    /** @param lastEventSeq latest event of the match; there is another page while the last item is before it */
    record EventList(List<MatchEventEnvelope> items, long lastEventSeq) {}

    record Opponent(UUID playerId, String displayName) {}

    /**
     * Match of the player of the session.
     *
     * @param team team of that player
     * @param winnerTeam null while playing or when nobody won
     * @param endReason null while playing
     * @param endedAt null while playing
     */
    record MatchSummary(
            UUID matchId, MatchPhase phase, Team team, Opponent opponent, MatchSnapshot.Tally roundWins,
            Team winnerTeam, EndReason endReason, Instant startedAt, Instant endedAt) {}

    record MatchHistory(List<MatchSummary> items, int page, int size, long totalItems) {}

    @GetMapping("/matches/{matchId}")
    MatchSnapshot get(@CurrentPlayerId UUID playerId, @PathVariable UUID matchId) {
        return snapshot(queries.snapshot(matchId, playerId));
    }

    @GetMapping("/matches/{matchId}/events")
    EventList events(
            @CurrentPlayerId UUID playerId, @PathVariable UUID matchId,
            @RequestParam(defaultValue = "0") @Min(0) long afterSeq,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int limit) {
        EventPage found = queries.events(matchId, playerId, afterSeq, limit);
        return new EventList(
                found.items().stream().map(event -> MatchEventEnvelope.of(matchId, event, json)).toList(),
                found.lastEventSeq());
    }

    @GetMapping("/players/me/matches")
    MatchHistory history(
            @CurrentPlayerId UUID playerId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        HistoryPage found = queries.history(playerId, page, size);
        Map<UUID, String> names = players.displayNames(
                found.items().stream().map(PlayedMatch::opponentId).collect(Collectors.toSet()));
        return new MatchHistory(found.items().stream().map(match -> summary(match, names)).toList(), page, size,
                found.totalItems());
    }

    @PostMapping("/rooms/{roomId}/start")
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<MatchSnapshot> start(@CurrentPlayerId UUID playerId, @PathVariable UUID roomId) {
        Match match = matches.start(roomId, playerId);
        return ResponseEntity.created(URI.create("/api/v1/matches/" + match.id()))
                .body(snapshot(new MatchView(match, Optional.empty())));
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

    private static MatchSummary summary(PlayedMatch match, Map<UUID, String> names) {
        MatchSnapshot.Tally roundWins = new MatchSnapshot.Tally(
                Math.toIntExact(match.redRoundWins()), Math.toIntExact(match.blueRoundWins()));
        return new MatchSummary(match.matchId(), match.phase(), match.team(),
                new Opponent(match.opponentId(), names.get(match.opponentId())), roundWins,
                match.winnerTeam(), match.endReason(), match.startedAt(), match.endedAt());
    }

    private MatchSnapshot snapshot(MatchView view) {
        Map<UUID, String> names = players.displayNames(
                view.match().players().stream().map(MatchPlayer::playerId).collect(Collectors.toSet()));
        return MatchSnapshot.of(view, names, clock.instant());
    }
}

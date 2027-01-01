package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.match.application.MatchQueryService;
import br.com.discstrike.match.application.MatchReadRepository.ShotDetails;
import br.com.discstrike.match.application.ShotReceipt;
import br.com.discstrike.match.application.ShotService;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.ShotStatus;
import br.com.discstrike.shared.CurrentPlayerId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/matches/{matchId}/shots")
class ShotController {

    private final ShotService shots;
    private final MatchQueryService queries;
    private final JsonMapper json;

    ShotController(ShotService shots, MatchQueryService queries, JsonMapper json) {
        this.shots = shots;
        this.queries = queries;
        this.json = json;
    }

    record Position(
            @NotNull @JsonDeserialize(using = StrictNumbers.Decimal.class) BigDecimal xMm,
            @NotNull @JsonDeserialize(using = StrictNumbers.Decimal.class) BigDecimal yMm) {}

    /** The player and the team come from the session; the range of the numbers belongs to the rules. */
    record ShotRequest(
            @NotNull UUID commandId,
            @NotNull @JsonDeserialize(using = StrictNumbers.Whole.class) Long expectedStateVersion,
            @NotNull @Valid Position position,
            @NotNull @JsonDeserialize(using = StrictNumbers.Decimal.class) BigDecimal angleDeg,
            @NotNull @JsonDeserialize(using = StrictNumbers.Decimal.class) BigDecimal powerPct,
            @NotNull @JsonDeserialize(using = StrictNumbers.Decimal.class) BigDecimal spinDegPerSec) {

        private LaunchRequest toDomain() {
            return new LaunchRequest(commandId, expectedStateVersion, position.xMm(), position.yMm(), angleDeg,
                    powerPct, spinDegPerSec);
        }
    }

    /** @param commandId known only by who sent it, so it is not in {@link ShotState} */
    record ShotAccepted(UUID matchId, UUID shotId, UUID commandId, ShotStatus status, long stateVersion) {}

    /** Official result, in public units and without the version of its stored format. */
    record ShotOutcome(
            List<MatchSnapshot.Disc> discs, MatchSnapshot.Tally score, List<UUID> removedDiscIds,
            ShotResultDocument.Metrics metrics) {

        static ShotOutcome of(ShotResultDocument result) {
            return new ShotOutcome(result.discs(), result.score(), result.removedDiscIds(), result.metrics());
        }
    }

    /**
     * Attempt seen by both players.
     *
     * @param kind LAUNCH or TIMEOUT
     * @param stateVersion current version of the match
     * @param settledAt null while there is no outcome
     * @param result null unless a launch was settled
     */
    record ShotState(
            UUID matchId, UUID shotId, String kind, Team team, int roundNumber, int attempt, ShotStatus status,
            long acceptedStateVersion, long stateVersion, Instant acceptedAt, Instant settledAt, ShotOutcome result) {}

    @GetMapping("/{shotId}")
    ShotState get(@CurrentPlayerId UUID playerId, @PathVariable UUID matchId, @PathVariable UUID shotId) {
        ShotDetails shot = queries.shot(matchId, shotId, playerId);
        ShotOutcome result = shot.resultJson() == null
                ? null
                : ShotOutcome.of(json.readValue(shot.resultJson(), ShotResultDocument.class));
        return new ShotState(matchId, shot.id(), shot.kind(), shot.team(), shot.roundNumber(), shot.attempt(),
                shot.status(), shot.acceptedStateVersion(), shot.stateVersion(), shot.acceptedAt(), shot.settledAt(),
                result);
    }

    /** 202 for a new shot, already stored but not simulated; 200 for a repeated command. */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    ResponseEntity<ShotAccepted> launch(
            @CurrentPlayerId UUID playerId, @PathVariable UUID matchId, @Valid @RequestBody ShotRequest request) {
        ShotReceipt receipt = shots.launch(matchId, playerId, request.toDomain());
        return ResponseEntity.status(receipt.repeated() ? HttpStatus.OK : HttpStatus.ACCEPTED)
                .body(new ShotAccepted(matchId, receipt.shotId(), request.commandId(), receipt.status(),
                        receipt.stateVersion()));
    }
}

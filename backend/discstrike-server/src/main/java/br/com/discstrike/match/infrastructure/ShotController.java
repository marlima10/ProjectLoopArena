package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.ShotReceipt;
import br.com.discstrike.match.application.ShotService;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.ShotStatus;
import br.com.discstrike.shared.CurrentPlayerId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

@RestController
@RequestMapping("/api/v1/matches/{matchId}/shots")
class ShotController {

    private final ShotService shots;

    ShotController(ShotService shots) {
        this.shots = shots;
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

    record ShotAccepted(UUID matchId, UUID shotId, UUID commandId, ShotStatus status, long stateVersion) {}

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

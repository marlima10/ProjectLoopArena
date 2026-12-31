package br.com.discstrike.match.domain;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.rules.LaunchCommand;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Launch asked by a player, in public units and not trusted. Numbers are kept in a canonical form, so 125 and
 * 125.000 make equal requests.
 *
 * @param commandId chosen by the client to repeat the request safely
 * @param expectedStateVersion version of the match the player was looking at
 */
public record LaunchRequest(
        UUID commandId, long expectedStateVersion, BigDecimal xMm, BigDecimal yMm, BigDecimal angleDeg,
        BigDecimal powerPct, BigDecimal spinDegPerSec) {

    private static final int MAX_DECIMALS = 3;
    /** Far above any legal value. */
    private static final BigDecimal HUGE = BigDecimal.valueOf(1_000_000);

    public LaunchRequest {
        Objects.requireNonNull(commandId, "commandId");
        xMm = canonical(xMm);
        yMm = canonical(yMm);
        angleDeg = canonical(angleDeg);
        powerPct = canonical(powerPct);
        spinDegPerSec = canonical(spinDegPerSec);
    }

    boolean isTooPrecise() {
        return Stream.of(xMm, yMm, angleDeg, powerPct, spinDegPerSec).anyMatch(value -> value.scale() > MAX_DECIMALS);
    }

    LaunchCommand toCommand(UUID discId, Team team) {
        return new LaunchCommand(discId, team, xMm.doubleValue(), yMm.doubleValue(), angleDeg.doubleValue(),
                powerPct.doubleValue(), spinDegPerSec.doubleValue());
    }

    /** Huge values are left as they are: they are always refused, and the largest exponents cannot be stripped. */
    private static BigDecimal canonical(BigDecimal value) {
        return value.abs().compareTo(HUGE) < 0 ? value.stripTrailingZeros() : value;
    }
}

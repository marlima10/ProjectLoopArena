package br.com.discstrike.match.application;

import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.application.ShotRepository.AcceptedCommand;
import br.com.discstrike.match.domain.AcceptedLaunch;
import br.com.discstrike.match.domain.LaunchRequest;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchRefusal;
import br.com.discstrike.match.domain.MatchTransition;
import br.com.discstrike.match.domain.ShotStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

@Service
public class ShotService {

    private final MatchCoordinator coordinator;
    private final ShotRepository shots;
    private final AttendanceRepository attendances;
    private final ShotRunner runner;
    private final MatchRules rules;
    private final Clock clock;

    public ShotService(
            MatchCoordinator coordinator, ShotRepository shots, AttendanceRepository attendances, ShotRunner runner,
            MatchRules rules, Clock clock) {
        this.coordinator = coordinator;
        this.shots = shots;
        this.attendances = attendances;
        this.runner = runner;
        this.rules = rules;
        this.clock = clock;
    }

    /**
     * Accepts a launch or finds the one already accepted for the same command. When it returns, the shot is
     * committed; its simulation only starts then and is not waited for. A match already decided by an absence takes
     * no new launch, even if it has not been ended yet.
     *
     * @throws MatchNotFoundException also when the player is not in the match, so that its existence is not revealed
     * @throws br.com.discstrike.match.domain.MatchRefusedException if the launch is refused; nothing is stored
     */
    public ShotReceipt launch(UUID matchId, UUID playerId, LaunchRequest request) {
        String bodyHash = hash(request);
        AtomicReference<ShotReceipt> receipt = new AtomicReference<>();
        Optional<MatchTransition> started = coordinator.coordinate(matchId, match -> {
            Team team = match.teamOf(playerId).orElseThrow(() -> new MatchNotFoundException(matchId));
            Optional<AcceptedCommand> previous = shots.findCommand(matchId, playerId, request.commandId());
            if (previous.isPresent()) {
                receipt.set(repeat(match, previous.get(), bodyHash));
                return Optional.empty();
            }
            Instant now = clock.instant();
            AcceptedLaunch accepted = match.launch(
                    request, team, UUID.randomUUID(), UUID.randomUUID(), match.engine(rules), now);
            if (attendances.find(matchId).departure(now).isPresent()) {
                throw match.refused(MatchRefusal.MATCH_NOT_AIMING);
            }
            shots.accept(accepted.shot(), bodyHash);
            MatchTransition transition = accepted.transition();
            receipt.set(new ShotReceipt(
                    accepted.shot().id(), ShotStatus.ACCEPTED, transition.match().stateVersion(), false));
            return Optional.of(transition);
        });
        started.ifPresent(transition -> runner.start(receipt.get().shotId(), transition.match()));
        return receipt.get();
    }

    private static ShotReceipt repeat(Match match, AcceptedCommand previous, String bodyHash) {
        if (!previous.bodyHash().equals(bodyHash)) {
            throw match.refused(MatchRefusal.COMMAND_ID_CONFLICT);
        }
        return new ShotReceipt(previous.shotId(), previous.status(), match.stateVersion(), true);
    }

    /** Stored with the shot: changing this format makes repeated commands of matches in progress look different. */
    private static String hash(LaunchRequest request) {
        String body = Stream.of(request.expectedStateVersion(), request.xMm(), request.yMm(), request.angleDeg(),
                        request.powerPct(), request.spinDegPerSec())
                .map(Object::toString)
                .collect(Collectors.joining("|"));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Every Java platform has SHA-256", exception);
        }
    }
}

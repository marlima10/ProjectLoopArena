package br.com.discstrike.match.application;

import br.com.discstrike.engine.match.MatchPhase;
import br.com.discstrike.match.application.MatchReadRepository.EventPage;
import br.com.discstrike.match.application.MatchReadRepository.HistoryPage;
import br.com.discstrike.match.application.MatchReadRepository.ShotDetails;
import br.com.discstrike.match.application.MatchReadRepository.StoredEvent;
import br.com.discstrike.match.application.MatchView.Simulation;
import br.com.discstrike.match.application.MatchView.SimulationStatus;
import br.com.discstrike.match.application.ShotRepository.SimulatedShot;
import br.com.discstrike.match.domain.Match;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a player may read of a match. Each answer comes from a single view of the database (repeatable read), without
 * holding the match: a change committed meanwhile is either entirely in the answer or not at all.
 *
 * <p>Who is not in the match gets {@link MatchNotFoundException}, so that its existence is not revealed.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class MatchQueryService {

    private final MatchReadRepository reads;
    private final MatchRepository matches;
    private final ShotRepository shots;
    private final ShotRunner runner;
    private final Clock clock;

    public MatchQueryService(
            MatchReadRepository reads, MatchRepository matches, ShotRepository shots, ShotRunner runner, Clock clock) {
        this.reads = reads;
        this.matches = matches;
        this.shots = shots;
        this.runner = runner;
        this.clock = clock;
    }

    /** @throws UnreadableMatchException if the stored state cannot be used by this server */
    public MatchView snapshot(UUID matchId, UUID playerId) {
        // Before the database: a shot that ends in between must not look like an interrupted one.
        boolean simulatedHere = runner.isSimulating(matchId);
        Optional<ShotFrame> frame = runner.latestFrame(matchId);
        requireParticipant(matchId, playerId);
        Match match = matches.findById(matchId).orElseThrow(() -> new MatchNotFoundException(matchId));
        return new MatchView(match, match.state().phase() == MatchPhase.SIMULATING
                ? Optional.of(simulationOf(match, simulatedHere, frame))
                : Optional.empty());
    }

    public ShotDetails shot(UUID matchId, UUID shotId, UUID playerId) {
        requireParticipant(matchId, playerId);
        return reads.findShot(matchId, shotId).orElseThrow(() -> new ShotNotFoundException(matchId, shotId));
    }

    /**
     * Events after {@code afterSeq}, without gaps.
     *
     * @throws EventHistoryExpiredException if some of them are no longer stored
     */
    public EventPage events(UUID matchId, UUID playerId, long afterSeq, int limit) {
        requireParticipant(matchId, playerId);
        EventPage page = reads.findEvents(matchId, afterSeq, limit);
        long expected = Math.clamp(page.lastEventSeq() - afterSeq, 0, limit);
        List<StoredEvent> items = page.items();
        if (items.size() != expected || expected > 0 && items.getLast().eventSeq() != afterSeq + expected) {
            throw new EventHistoryExpiredException(matchId, afterSeq);
        }
        return page;
    }

    public HistoryPage history(UUID playerId, int page, int size) {
        return reads.findHistory(playerId, page, size);
    }

    public boolean isParticipant(UUID matchId, UUID playerId) {
        return reads.isParticipant(matchId, playerId);
    }

    private void requireParticipant(UUID matchId, UUID playerId) {
        if (!reads.isParticipant(matchId, playerId)) {
            throw new MatchNotFoundException(matchId);
        }
    }

    private Simulation simulationOf(Match match, boolean simulatedHere, Optional<ShotFrame> frame) {
        SimulatedShot shot = shots.findSimulated(match.id(), match.stateVersion()).orElseThrow(() ->
                new UnreadableMatchException(match.id(), "no shot was accepted in version " + match.stateVersion()));
        SimulationStatus status = switch (shot.status()) {
            case ACCEPTED -> simulatedHere || clock.instant().isBefore(shot.acceptedAt().plus(ShotRecovery.GRACE))
                    ? SimulationStatus.RUNNING
                    : SimulationStatus.RECOVERING;
            case FAILED_RECOVERY -> SimulationStatus.FAILED_RECOVERY;
            case SETTLED, VOIDED -> throw new UnreadableMatchException(match.id(), "its shot is already over");
        };
        Optional<ShotFrame> current = frame.filter(latest -> status == SimulationStatus.RUNNING
                && latest.shotId().equals(shot.shotId()) && latest.stateVersion() == match.stateVersion());
        return new Simulation(shot.shotId(), status, shot.acceptedAt(), current);
    }
}

package br.com.discstrike.match.application;

import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.domain.ExpiredTurn;
import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** A turn that runs out loses its attempt; an interval that runs out starts the next round. */
@Service
public class DeadlinePolicy implements DeadlineExpiration {

    private final ShotRepository shots;
    private final MatchRules rules;

    public DeadlinePolicy(ShotRepository shots, MatchRules rules) {
        this.shots = shots;
        this.rules = rules;
    }

    @Override
    public MatchTransition expire(Match match, Instant now) {
        return switch (match.state().phase()) {
            case AIMING -> {
                ExpiredTurn expired = match.expireTurn(UUID.randomUUID(), rules, now);
                shots.expire(expired);
                yield expired.transition();
            }
            case ROUND_INTERVAL -> match.startNextRound(rules, now);
            case SIMULATING, FINISHED, ABANDONED ->
                    throw new IllegalStateException("Phase " + match.state().phase() + " has no deadline");
        };
    }
}

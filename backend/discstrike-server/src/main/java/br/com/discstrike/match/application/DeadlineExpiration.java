package br.com.discstrike.match.application;

import br.com.discstrike.match.domain.Match;
import br.com.discstrike.match.domain.MatchTransition;
import java.time.Instant;

/**
 * Decides what happens to a match whose current deadline is over, which may be to end it for an earlier cause. Runs
 * inside the coordinator.
 */
@FunctionalInterface
public interface DeadlineExpiration {

    MatchTransition expire(Match match, Instant now);
}

package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.DeadlineExpiration;
import br.com.discstrike.match.application.MatchCoordinator;
import br.com.discstrike.match.application.MatchDeadlines;
import br.com.discstrike.match.application.MatchRepository;
import java.time.Clock;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Off until there is a {@link DeadlineExpiration}: turning it on without one stops the server at startup. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("discstrike.match.deadline-scheduler.enabled")
@EnableScheduling
class MatchDeadlineConfiguration {

    @Bean
    MatchDeadlines matchDeadlines(
            MatchRepository matches, MatchCoordinator coordinator, DeadlineExpiration expiration, Clock clock,
            @Qualifier("applicationTaskExecutor") Executor executor) {
        return new MatchDeadlines(matches, coordinator, expiration, clock, executor);
    }

    @Bean
    MatchDeadlineScheduler matchDeadlineScheduler(MatchDeadlines deadlines) {
        return new MatchDeadlineScheduler(deadlines);
    }
}

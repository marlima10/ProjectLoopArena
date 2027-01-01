package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.AttendanceRepository;
import br.com.discstrike.match.application.AttendanceService;
import br.com.discstrike.match.application.DeadlineExpiration;
import br.com.discstrike.match.application.MatchAbsences;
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

/** Turned off, matches never run out of time by themselves; only tests that control the clock do it. */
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
    MatchAbsences matchAbsences(
            AttendanceRepository attendances, AttendanceService service, Clock clock,
            @Qualifier("applicationTaskExecutor") Executor executor) {
        return new MatchAbsences(attendances, service, clock, executor);
    }

    @Bean
    MatchDeadlineScheduler matchDeadlineScheduler(MatchDeadlines deadlines, MatchAbsences absences) {
        return new MatchDeadlineScheduler(deadlines, absences);
    }
}

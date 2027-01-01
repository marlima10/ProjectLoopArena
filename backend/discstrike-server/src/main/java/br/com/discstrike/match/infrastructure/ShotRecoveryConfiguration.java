package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.match.application.MatchCoordinator;
import br.com.discstrike.match.application.MatchRepository;
import br.com.discstrike.match.application.ShotRecovery;
import br.com.discstrike.match.application.ShotRepository;
import br.com.discstrike.match.application.ShotRunner;
import java.time.Clock;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Turned off, interrupted shots stay pending; only tests that decide when to recover do it. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("discstrike.match.shot-recovery.enabled")
@EnableScheduling
class ShotRecoveryConfiguration {

    @Bean
    ShotRecovery shotRecovery(
            ShotRepository shots, MatchRepository matches, MatchCoordinator coordinator, ShotRunner runner,
            PhysicsConfig physics, Clock clock, ApplicationEventPublisher events,
            @Qualifier("applicationTaskExecutor") Executor executor) {
        return new ShotRecovery(shots, matches, coordinator, runner, physics, clock, events, executor);
    }

    @Bean
    Trigger shotRecoveryTrigger(ShotRecovery recovery) {
        return new Trigger(recovery);
    }

    /** The first search runs as soon as the server starts. */
    record Trigger(ShotRecovery recovery) {

        @Scheduled(fixedDelayString = "${discstrike.match.shot-recovery.interval}")
        void dispatchInterrupted() {
            recovery.dispatchInterrupted();
        }
    }
}

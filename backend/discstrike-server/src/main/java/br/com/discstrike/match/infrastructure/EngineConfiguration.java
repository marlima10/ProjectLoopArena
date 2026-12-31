package br.com.discstrike.match.infrastructure;

import br.com.discstrike.engine.match.MatchEngine;
import br.com.discstrike.engine.model.Team;
import br.com.discstrike.engine.physics.PhysicsConfig;
import br.com.discstrike.engine.rules.MatchRules;
import br.com.discstrike.match.application.StarterDraw;
import java.security.SecureRandom;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Chooses the physics and rules versions used by new matches. */
@Configuration(proxyBeanMethods = false)
class EngineConfiguration {

    @Bean
    PhysicsConfig physicsConfig() {
        return PhysicsConfig.java1();
    }

    @Bean
    MatchRules matchRules() {
        return MatchRules.digital03();
    }

    @Bean
    MatchEngine matchEngine(PhysicsConfig physicsConfig, MatchRules matchRules) {
        return new MatchEngine(physicsConfig, matchRules);
    }

    @Bean
    StarterDraw starterDraw() {
        SecureRandom random = new SecureRandom();
        return () -> random.nextBoolean() ? Team.RED : Team.BLUE;
    }
}

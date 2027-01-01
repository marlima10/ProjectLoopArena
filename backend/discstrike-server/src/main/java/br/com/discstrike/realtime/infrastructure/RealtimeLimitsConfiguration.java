package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.realtime.application.ConnectionLimits;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RealtimeProperties.class)
class RealtimeLimitsConfiguration {

    private static final int QUEUE_CAPACITY = 10_000;

    @Bean
    ConnectionLimits connectionLimits(RealtimeProperties properties) {
        return properties.limits();
    }

    /** Separate from the executor of the simulations, so that a slow client does not delay a match. */
    @Bean
    ThreadPoolTaskExecutor realtimeOutboundExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        int threads = Math.max(4, Runtime.getRuntime().availableProcessors());
        executor.setCorePoolSize(threads);
        executor.setMaxPoolSize(threads);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setThreadNamePrefix("realtime-out-");
        return executor;
    }
}

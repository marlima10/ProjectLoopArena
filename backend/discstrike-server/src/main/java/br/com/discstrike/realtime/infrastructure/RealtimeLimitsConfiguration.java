package br.com.discstrike.realtime.infrastructure;

import br.com.discstrike.realtime.application.ConnectionLimits;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RealtimeProperties.class)
class RealtimeLimitsConfiguration {

    @Bean
    ConnectionLimits connectionLimits(RealtimeProperties properties) {
        return properties.limits();
    }

    /**
     * Separate from the executor of the simulations, so that a slow client does not delay a match. A slow client
     * holds its own virtual thread and not one that the others need.
     */
    @Bean
    SimpleAsyncTaskExecutor realtimeOutboundExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("realtime-out-");
        executor.setVirtualThreads(true);
        return executor;
    }
}

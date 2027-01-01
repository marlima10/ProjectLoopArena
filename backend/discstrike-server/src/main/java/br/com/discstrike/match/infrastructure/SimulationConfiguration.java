package br.com.discstrike.match.infrastructure;

import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;

@Configuration(proxyBeanMethods = false)
class SimulationConfiguration {

    private static final Duration STOP_LIMIT = Duration.ofSeconds(5);

    /**
     * A shot in real time is asleep almost always, and a pool would limit how many matches play at once. Virtual
     * threads cost little while asleep, and share the processors while they compute. There is at most one per match.
     */
    @Bean
    SimpleAsyncTaskExecutor simulationExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("simulation-");
        executor.setVirtualThreads(true);
        // The shots interrupted here stay accepted, and the next start of the server finishes them.
        executor.setCancelRemainingTasksOnClose(true);
        executor.setTaskTerminationTimeout(STOP_LIMIT.toMillis());
        return executor;
    }
}

package br.com.discstrike.match.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import br.com.discstrike.match.application.AttendanceRepository;
import br.com.discstrike.match.application.AttendanceService;
import br.com.discstrike.match.application.DeadlineExpiration;
import br.com.discstrike.match.application.MatchAbsences;
import br.com.discstrike.match.application.MatchCoordinator;
import br.com.discstrike.match.application.MatchDeadlines;
import br.com.discstrike.match.application.MatchRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

class MatchDeadlineConfigurationTest {

    /** The task scheduler is a mock, so nothing runs on its own. */
    private final ApplicationContextRunner server = new ApplicationContextRunner()
            .withUserConfiguration(MatchDeadlineConfiguration.class)
            .withBean(MatchRepository.class, () -> mock(MatchRepository.class))
            .withBean(MatchCoordinator.class, () -> mock(MatchCoordinator.class))
            .withBean(AttendanceRepository.class, () -> mock(AttendanceRepository.class))
            .withBean(AttendanceService.class, () -> mock(AttendanceService.class))
            .withBean(Clock.class, Clock::systemUTC)
            .withBean("applicationTaskExecutor", Executor.class, () -> Runnable::run)
            .withBean(TaskScheduler.class, () -> mock(TaskScheduler.class))
            .withPropertyValues("discstrike.match.deadline-scheduler.interval=250ms");

    private final ApplicationContextRunner turnedOn =
            server.withPropertyValues("discstrike.match.deadline-scheduler.enabled=true");

    @Test
    void canBeTurnedOff() {
        server.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(MatchDeadlineScheduler.class));
    }

    @Test
    void searchesAtTheConfiguredInterval() {
        turnedOn.withBean(DeadlineExpiration.class, () -> mock(DeadlineExpiration.class)).run(context ->
                assertThat(context.getBean(ScheduledTaskHolder.class).getScheduledTasks())
                        .hasSize(2)
                        .allSatisfy(scheduled -> assertThat(scheduled.getTask()).isInstanceOfSatisfying(
                                FixedDelayTask.class,
                                task -> assertThat(task.getIntervalDuration()).isEqualTo(Duration.ofMillis(250)))));
    }

    @Test
    void doesNotStartWithoutKnowingWhatToDoWithAnExpiredDeadline() {
        turnedOn.run(context -> assertThat(context).getFailure()
                .hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class)
                .hasMessageContaining(DeadlineExpiration.class.getSimpleName()));
    }

    @Test
    void eachRunSendsTheDueDeadlines() {
        MatchDeadlines deadlines = mock(MatchDeadlines.class);
        MatchAbsences absences = mock(MatchAbsences.class);
        MatchDeadlineScheduler scheduler = new MatchDeadlineScheduler(deadlines, absences);

        scheduler.dispatchDue();
        verify(deadlines).dispatchDue();
        verifyNoInteractions(absences);

        scheduler.dispatchAbsences();
        verify(absences).dispatchDue();
    }
}

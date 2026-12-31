package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.MatchDeadlines;
import org.springframework.scheduling.annotation.Scheduled;

/** Only the trigger: the interval delays the reaction, never the official deadline. */
class MatchDeadlineScheduler {

    private final MatchDeadlines deadlines;

    MatchDeadlineScheduler(MatchDeadlines deadlines) {
        this.deadlines = deadlines;
    }

    @Scheduled(fixedDelayString = "${discstrike.match.deadline-scheduler.interval}")
    void dispatchDue() {
        deadlines.dispatchDue();
    }
}

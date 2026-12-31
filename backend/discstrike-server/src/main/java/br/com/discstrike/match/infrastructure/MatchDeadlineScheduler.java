package br.com.discstrike.match.infrastructure;

import br.com.discstrike.match.application.MatchAbsences;
import br.com.discstrike.match.application.MatchDeadlines;
import org.springframework.scheduling.annotation.Scheduled;

/** Only the trigger: the interval delays the reaction, never the official deadline. */
class MatchDeadlineScheduler {

    private static final String INTERVAL = "${discstrike.match.deadline-scheduler.interval}";

    private final MatchDeadlines deadlines;
    private final MatchAbsences absences;

    MatchDeadlineScheduler(MatchDeadlines deadlines, MatchAbsences absences) {
        this.deadlines = deadlines;
        this.absences = absences;
    }

    @Scheduled(fixedDelayString = INTERVAL)
    void dispatchDue() {
        deadlines.dispatchDue();
    }

    /** Separate task: a failure in one search does not stop the other. */
    @Scheduled(fixedDelayString = INTERVAL)
    void dispatchAbsences() {
        absences.dispatchDue();
    }
}

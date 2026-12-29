package com.acttub.actingapi.coaching.feedback.adapter.sched;

import java.time.Clock;

import com.acttub.actingapi.coaching.feedback.app.ExitSurveyContacts;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 90일 지난 이탈 설문의 연락처를 하루에 한 번 비운다 (practice.feedback). */
@Component
@ConditionalOnProperty(name = "EXIT_SURVEY_CONTACT_PURGE_ENABLED", havingValue = "true", matchIfMissing = true)
class ExitSurveyContactScheduler {

    private final ExitSurveyContacts contacts;
    private final FailureReporter failureReporter;
    private final Clock clock;

    ExitSurveyContactScheduler(ExitSurveyContacts contacts, FailureReporter failureReporter, Clock clock) {
        this.contacts = contacts;
        this.failureReporter = failureReporter;
        this.clock = clock;
    }

    @Scheduled(
            fixedDelayString = "${EXIT_SURVEY_CONTACT_PURGE_INTERVAL_MS:86400000}",
            initialDelayString = "${EXIT_SURVEY_CONTACT_PURGE_INITIAL_DELAY_MS:120000}")
    void run() {
        try {
            contacts.purgeExpired(clock.instant());
        } catch (RuntimeException failure) {
            failureReporter.report(failure, new FailureContext("ExitSurveyContactScheduler.run"));
        }
    }
}

package com.acttub.actingapi.coaching.practice.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpTimeoutException;
import java.util.Arrays;

import com.acttub.actingapi.coaching.analysis.app.AnalysisWorker;
import com.acttub.actingapi.coaching.analysis.app.UnsupportedMediaError;
import com.acttub.actingapi.platform.ledger.ExternalOperationFailureClassification;
import com.acttub.actingapi.platform.observability.FailureKind;
import io.swagger.v3.oas.annotations.media.Schema;
import org.junit.jupiter.api.Test;

/** 앱은 이 값으로 실패 안내와 단추를 고른다. 워커가 적는 값이 응답의 값 목록에 없으면 앱이 모르는 채로 나간다. */
class PracticeJobFailureReasonTest {
    @Test
    void theResponseListsEveryReasonTheWorkerWrites() throws Exception {
        String[] listed = PracticeDtos.JobResponse.class.getDeclaredMethod("failureReason").getAnnotation(Schema.class).allowableValues();
        assertThat(listed).contains(AnalysisWorker.errorCode(new HttpTimeoutException("slow")),
                AnalysisWorker.errorCode(new UnsupportedMediaError("bad")),
                AnalysisWorker.FACE_MOSAIC_UNAVAILABLE, "practice_not_found", "max_attempts", "shutdown", "cancelled", "account_deactivated",
                ExternalOperationFailureClassification.EXPECTED)
                .contains(Arrays.stream(FailureKind.values()).map(FailureKind::tagValue).toArray(String[]::new));
    }
}

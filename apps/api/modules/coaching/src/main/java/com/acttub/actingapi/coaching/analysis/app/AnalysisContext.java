package com.acttub.actingapi.coaching.analysis.app;

import java.util.UUID;

/** 분석 operation이 외부 I/O를 시작하기 전에 읽는 불변 입력 스냅샷. */
public record AnalysisContext(
        UUID operationId,
        UUID sessionId,
        String objectKey,
        String mimeType,
        String etag,
        Integer durationMs,
        String situation,
        String characterContext,
        String goal,
        String blockageKind,
        String blockageDetail,
        String experienceVersion,
        UUID userId,
        // 얼굴 가리기를 켠 회차(practice.start). 분석·코치는 원본 대신 얼굴을 가린 사본을 본다.
        boolean faceMosaic) {

    /** 얼굴 가리기가 없던 때의 모양. 옛 원장과 옛 시험이 쓴다. */
    public AnalysisContext(UUID operationId, UUID sessionId, String objectKey, String mimeType, String etag,
            Integer durationMs, String situation, String characterContext, String goal, String blockageKind,
            String blockageDetail, String experienceVersion, UUID userId) {
        this(operationId, sessionId, objectKey, mimeType, etag, durationMs, situation, characterContext, goal,
                blockageKind, blockageDetail, experienceVersion, userId, false);
    }

    /** 기기가 적어 보낸 길이 대신 내려받은 파일로 잰 길이를 담은 사본. */
    AnalysisContext measured(int durationMs) {
        return new AnalysisContext(operationId, sessionId, objectKey, mimeType, etag, durationMs, situation, characterContext,
                goal, blockageKind, blockageDetail, experienceVersion, userId, faceMosaic);
    }
}

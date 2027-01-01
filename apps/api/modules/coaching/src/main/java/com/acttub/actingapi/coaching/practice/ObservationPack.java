package com.acttub.actingapi.coaching.practice;

import java.util.List;
import java.util.UUID;

/**
 * 세션 하나에 대한 최신 관찰 묶음. {@code summaries} 의 가장 최근 행에서 온다.
 *
 * <p>연습에서는 저장된 요약의 ID를 함께 읽는다. 외부 연동의 {@code integration/observation/ObservationPack}은
 * 장면 요약과 발화 분석도 담는 별도의 값이다.
 */
record ObservationPack(
        UUID summaryId,
        List<Observation> observations,
        List<String> uncertainties) {

    /**
     * 빈 묶음을 null 이 아니라 빈 리스트로 받는다. 저장된 관찰이
     * 아직 없는 요약 행은 JSONB 가 비어 온다. 여기서 NPE 를 내면 "관찰이 없다" 가 500 이 된다.
     */
    public ObservationPack {
        observations = observations == null ? List.of() : List.copyOf(observations);
        uncertainties = uncertainties == null ? List.of() : List.copyOf(uncertainties);
    }
}

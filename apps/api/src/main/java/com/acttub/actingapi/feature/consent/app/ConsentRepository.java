package com.acttub.actingapi.feature.consent.app;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.feature.consent.domain.ConsentDocument;
import com.acttub.actingapi.feature.consent.domain.ConsentEvent;
import com.acttub.actingapi.feature.consent.domain.CurrentConsent;

/**
 * consent 가 저장소에 요구하는 것 — 문서와 이력.
 *
 * <p>없음을 {@code null} 로 알린다(ADR-018). 이 포트의 연산은 전부 갈래가 하나다 —
 * {@code findDocument} 만 없을 수 있고, 나머지는 빈 목록이 곧 답이다.
 */
public interface ConsentRepository {

    /**
     * 종류마다 <b>현재 판</b>(가장 최근에 발행한 판) 하나씩. <b>종류 순</b>이다.
     *
     * <p>이 순서가 곧 {@code /v2/consents/documents}·{@code /v2/consents/pending} 과 로그인·게이트
     * 응답의 순서다.
     */
    List<ConsentDocument> listLatestDocuments();

    /**
     * {@link #listLatestDocuments} 와 같되 본문을 읽지 않는다 — {@code body} 가 {@code null} 이다. 동의 확인이
     * 통과를 판정하는 데만 쓰고 응답에 싣지 않는다.
     */
    List<ConsentDocument> listLatestDocumentsWithoutBody();

    /** 없으면 {@code null}. */
    ConsentDocument findDocument(UUID documentId);

    /** 문서마다 이 사람의 <b>마지막</b> 행위 한 줄씩. 그 판의 종류와 필수 여부를 함께 읽는다. */
    List<CurrentConsent> currentConsentsOf(UUID userId);

    ConsentEvent record(UUID userId, UUID documentId, String action, Instant occurredAt);

    /** 게스트가 "만 14세 이상이에요"를 확인한 적이 있는가({@code users.age_confirmed_at}). */
    boolean ageConfirmed(UUID userId);

    /** 확인한 시각을 남긴다. 이미 있으면 처음 값을 그대로 둔다. */
    void confirmAge(UUID userId, Instant now);
}

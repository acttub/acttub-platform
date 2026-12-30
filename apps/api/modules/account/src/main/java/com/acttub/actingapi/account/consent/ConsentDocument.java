package com.acttub.actingapi.account.consent;

import com.acttub.actingapi.account.auth.PendingConsent;
import java.time.Instant;
import java.util.UUID;

/**
 * 동의 문서 한 판. docs/ARCHITECTURE.md 가 말하는 Domain Model 이며 {@code consent_documents} 행을
 * 옮겨 담는다.
 *
 * <p>{@code type} 을 {@code ConsentType} 이 아니라 문자열로 들고 있다 — 그 열거형은
 * {@code jakarta.persistence.Converter} 를 끌고 있고, 값은 그대로 응답에 실려 나간다.
 */
record ConsentDocument(
        UUID id,
        String type,
        String version,
        String title,
        String body,
        boolean required,
        Instant publishedAt) {

    /**
     * 이 문서에 대한 마지막 행위가 <b>결정</b>인가.
     *
     * @param lastAction 이 판에 대한 <b>마지막</b> 행위. 한 번도 없었으면 {@code null}
     *
     * <p>동의는 언제나 결정이다. 거절은 <b>선택 문서에서만</b> 결정이다 — 필수 문서는 거절할 길이
     * 없고, 0.1.0 이전에 남은 필수 문서의 거절 기록은 미결정과 같게 다룬다.
     */
    public boolean decidedBy(String lastAction) {
        return decides(required, lastAction);
    }

    static boolean decides(boolean required, String lastAction) {
        return "granted".equals(lastAction) || (!required && "declined".equals(lastAction));
    }

    /**
     * 서비스 진입 때 묻는 문서인가. 대본 리딩 고품질 목소리(ADR-033)와 대본 나누기(reading.script)는 그 기능을 쓸
     * 때만 묻는다 — 진입에서 묻게 하면 새 판을 올린 날 모든 회원이 쓰지도 않을 기능의 동의 화면을 다시 본다.
     */
    public boolean askedAtEntry() {
        return !"cloud_voice".equals(type) && !"script_split".equals(type);
    }

    /** 회원의 미결정 목록과 가입 화면에 같은 순서로 내보낸다. */
    PendingConsent pending() {
        return new PendingConsent(id, type, version, title, body, required, publishedAt);
    }
}

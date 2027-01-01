package com.acttub.actingapi.account.consent;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.PendingConsent;
import com.acttub.actingapi.platform.schema.ConsentAction;
import com.acttub.actingapi.platform.schema.ConsentType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

final class ConsentDtos {
    private ConsentDtos() {
    }

    record ConsentDocumentsResponse(List<PendingConsent> documents) {
    }

    record ConsentNoticesResponse(List<ConsentNotice> notices) {
    }

    record ConsentEntryDocument(UUID id, @Schema(implementation = ConsentType.class) String type, String version,
            String title, String body, boolean required, Instant publishedAt,
            @Schema(nullable = true, allowableValues = {"granted", "declined"}) String currentDecision,
            @Schema(nullable = true) Instant decidedAt) {
    }

    enum ConsentEntryStatus {
        allowed,
        decision_required
    }

    record ConsentEntryResponse(ConsentEntryStatus entryStatus, List<ConsentEntryDocument> documents,
            List<ConsentEntryDocument> undecidedDocuments) {
    }

    record ConsentEventResponse(UUID id, UUID documentId, @Schema(implementation = ConsentAction.class) String action,
            Instant occurredAt) {
    }

    record ConsentDocumentOutdatedError(@Schema(allowableValues = "consent_document_outdated") String detail) {
    }

    // consents.py:ConsentRequest 가 extra 를 지정하지 않아 unknown key 를 받는다.
    // openapi.json 의 ConsentRequest 에도 additionalProperties 가 없다 (apps/api/CONTRACT.md §6-3 의 허용 5개 중 하나).
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ConsentRequest(
            @NotNull String documentId,
            @NotNull ConsentDecision action,
            // 게스트의 첫 동의에만 필요하다 — "만 14세 이상이에요" 확인. 회원은 가입 제출(SignupRequest)에서 확인한다.
            Boolean ageConfirmed) {
    }

    /** 결정 값({@code ConsentAction})과 같은 둘이다. 탈퇴 뒤 보관 동의 철회는 운영자가 DB 에 declined 로 적는다. */
    enum ConsentDecision {
        granted,
        declined
    }
}

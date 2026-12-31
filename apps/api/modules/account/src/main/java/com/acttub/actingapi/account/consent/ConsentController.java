package com.acttub.actingapi.account.consent;

import java.util.Locale;

import com.acttub.actingapi.account.consent.ConsentDtos.ConsentDocumentOutdatedError;
import com.acttub.actingapi.account.consent.ConsentDtos.ConsentDocumentsResponse;
import com.acttub.actingapi.account.consent.ConsentDtos.ConsentEntryDocument;
import com.acttub.actingapi.account.consent.ConsentDtos.ConsentEntryResponse;
import com.acttub.actingapi.account.consent.ConsentDtos.ConsentEntryStatus;
import com.acttub.actingapi.account.consent.ConsentDtos.ConsentEventResponse;
import com.acttub.actingapi.account.consent.ConsentDtos.ConsentNoticesResponse;
import com.acttub.actingapi.account.consent.ConsentDtos.ConsentRequest;
import com.acttub.actingapi.platform.schema.ConsentAction;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "v2-consents")
@RestController
@RequestMapping("/v2/consents")
@Access(AccessLevel.OUTSIDE_GATE)
class ConsentController {
    private final ConsentService consents;
    private final AccessGate auth;

    ConsentController(ConsentService consents, AccessGate auth) {
        this.consents = consents;
        this.auth = auth;
    }

    @SecurityRequirements
    @GetMapping("/documents")
    ConsentDocumentsResponse listDocuments() {
        return new ConsentDocumentsResponse(consents.currentDocuments());
    }

    @Operation(description = """
                    동의 대상이 아닌 고지 문서(개인정보 처리방침)의 전문. 누구나 읽는다. 공개 페이지가
                    동의 문서의 현재 판과 함께 싣는다.""")
    @SecurityRequirements
    @GetMapping("/notices")
    ConsentNoticesResponse listNotices() {
        return new ConsentNoticesResponse(consents.notices());
    }

    @GetMapping("/pending")
    ConsentDocumentsResponse listPendingDocuments(HttpServletRequest request) {
        var user = auth.rateLimitedUser(request);
        return new ConsentDocumentsResponse(
                consents.pendingDocuments(user.id(), user.guest()).stream().map(ConsentDocument::pending).toList());
    }

    @GetMapping("/entry")
    ConsentEntryResponse getConsentEntry(
            @Parameter(description = "false 면 문서 본문을 빈 글로 준다. 판정만 다시 볼 때 쓴다.")
            @RequestParam(name = "include_body", defaultValue = "true") boolean includeBody,
            HttpServletRequest request) {
        // 게스트에게도 열려 있다 — 웹은 이 응답의 privacy 행 하나로 계측을 켠다.
        var user = auth.rateLimitedUser(request);
        return entry(consents.entryFor(user.id(), user.guest()), includeBody);
    }

    // 동의 결과를 오류보다 먼저 문서에 등록한다.
    @ApiResponse(responseCode = "201", description = "새 결정을 쌓았다",
            content = @Content(schema = @Schema(implementation = ConsentEventResponse.class)))
    @ApiResponse(responseCode = "200", description = "지금 결정과 같은 결정이다. 행을 늘리지 않고 이미 있는 결정을 돌려준다")
    @ApiResponse(responseCode = "409",
            description = "현재 판이 아닌 문서에 결정을 보냈다",
            content = @Content(schema = @Schema(implementation = ConsentDocumentOutdatedError.class)))
    @PostMapping
    ResponseEntity<ConsentEventResponse> recordConsent(
            @Valid @RequestBody ConsentRequest body,
            HttpServletRequest request) {
        var user = auth.rateLimitedUser(request);
        // 받은 이름을 DB 값으로 옮기는 자리는 여기다 — 열거형이 배관(JPA)을 끌고 있어
        // 도메인으로 들일 수 없고, 요청의 어휘를 저장 값으로 옮기는 것은 web 의 일이다.
        // Jackson 이 먼저 걸러 주므로 이 변환은 실패하지 않는다.
        String action = ConsentAction
                .valueOf(body.action().name().toUpperCase(Locale.ROOT))
                .dbValue();
        ConsentService.Recorded recorded = consents.record(
                user.id(), body.documentId(), action, user.guest(), Boolean.TRUE.equals(body.ageConfirmed()));
        return ResponseEntity.status(recorded.created() ? 201 : 200).body(new ConsentEventResponse(
                recorded.event().id(),
                recorded.event().documentId(),
                recorded.event().action(),
                recorded.event().occurredAt()));
    }

    private static ConsentEntryResponse entry(ConsentEntry entry, boolean includeBody) {
        ConsentEntryStatus status = switch (entry.status()) {
            case ALLOWED -> ConsentEntryStatus.allowed;
            case DECISION_REQUIRED -> ConsentEntryStatus.decision_required;
        };
        return new ConsentEntryResponse(
                status,
                entry.documents().stream().map(row -> entryDocument(row, includeBody)).toList(),
                entry.undecidedDocuments().stream()
                        .map(row -> entryDocument(row, includeBody))
                        .toList());
    }

    private static ConsentEntryDocument entryDocument(ConsentEntry.DocumentDecision row, boolean includeBody) {
        ConsentDocument document = row.document();
        String currentDecision = row.isUndecided() ? null : row.currentDecision().action();
        return new ConsentEntryDocument(
                document.id(),
                document.type(),
                document.version(),
                document.title(),
                includeBody ? document.body() : "",
                document.required(),
                document.publishedAt(),
                currentDecision,
                row.isUndecided() ? null : row.currentDecision().occurredAt());
    }
}

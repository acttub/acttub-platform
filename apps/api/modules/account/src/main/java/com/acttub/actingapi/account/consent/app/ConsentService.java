package com.acttub.actingapi.account.consent.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import com.acttub.actingapi.account.auth.app.AcceptedConsent;
import com.acttub.actingapi.account.auth.app.PendingConsent;
import com.acttub.actingapi.account.auth.app.PendingConsentDocuments;
import com.acttub.actingapi.account.auth.app.SignupDecision;
import com.acttub.actingapi.account.consent.domain.ConsentDocument;
import com.acttub.actingapi.account.consent.domain.ConsentEntry;
import com.acttub.actingapi.account.consent.domain.ConsentEvent;
import com.acttub.actingapi.account.consent.domain.ConsentNotice;
import com.acttub.actingapi.account.consent.domain.CurrentConsent;
import com.acttub.actingapi.platform.security.PendingConsentGate;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.stereotype.Service;

/**
 * 동의 문서 조회와 기록의 규칙.
 *
 * <p>문서와 결정을 함께 해석하는 일은 전부 여기서 한다 — 그래서 그것을 묻는 바깥 포트 둘
 * (배관의 {@link PendingConsentGate}, 로그인·가입의 {@link PendingConsentDocuments})도 위임만 하는
 * 어댑터 없이 직접 구현한다 (ADR-017). 간선은 {@code consent} → {@code auth} 한 방향이다.
 */
@Service
public class ConsentService implements PendingConsentGate, PendingConsentDocuments {
    /**
     * 기존 회원에게 새 판을 묻기 시작한 뒤 게이트가 막을 때까지의 시간. 운영 DB 에서 한 달 안에 돌아오는 회원의 약
     * 95% 가 3주 안에 돌아왔다(SOMA-1194). dev·운영이 같도록 설정으로 빼지 않는다.
     */
    private static final Duration GATE_AFTER_ASKING = Duration.ofDays(21);

    private final ConsentRepository consents;
    private final RecentConsentDocuments recentDocuments;
    private final ConsentNoticeSource notices;
    private final Clock clock;
    private final ReconsentSchedule schedule;

    public ConsentService(
            ConsentRepository consents,
            RecentConsentDocuments recentDocuments,
            ConsentNoticeSource notices,
            Clock clock,
            ReconsentSchedule schedule) {
        this.consents = consents;
        this.recentDocuments = recentDocuments;
        this.notices = notices;
        this.clock = clock;
        this.schedule = schedule;
    }

    /** 종류마다 현재 판 하나씩. 약관 · 수집·이용 동의 · AI 분석 · 탈퇴 후 보관 순이다. */
    public List<ConsentDocument> latestDocuments() {
        return consents.listLatestDocuments();
    }

    /** 동의 대상이 아닌 고지 문서(개인정보 처리방침). 공개 페이지가 동의 문서와 함께 싣는다. */
    public List<ConsentNotice> notices() {
        return notices.notices();
    }

    /** 현재 판 가운데 이 사람에게 결정을 묻는 문서. 선택 문서도 센다. 재동의는 묻기 시작한 시각부터 센다. */
    public List<ConsentDocument> pendingDocuments(UUID userId) {
        return pendingDocuments(userId, false);
    }

    /** 게스트에게는 선택 문서를 묻지 않는다 — 선택 문서는 회원에게만 묻는다. */
    public List<ConsentDocument> pendingDocuments(UUID userId, boolean guest) {
        return undecided(userId, guest, type -> true, this::askingFrom);
    }

    /**
     * 미결정 문서 가운데 종류가 {@code types} 에 드는 것. 게이트가 요청마다 부르는 자리이고 묻는 쪽({@code /pending},
     * 로그인)도 같이 쓴다. 재동의를 언제부터 셀지는 {@code deferUntil} 이 정한다.
     *
     * <p>통과는 잠깐 기억해 둔 본문 없는 목록으로 판정한다({@link RecentConsentDocuments}). 미결정이 남을 때만 본문까지 새로 읽어 같은 판정을 다시 한다 — 그때의 응답(403
     * {@code pending_consents}, 로그인, {@code /pending})에는 본문이 실린다. 두 번째 판정도 같은 결정 기록으로 하므로
     * 그 사이에 새 판이 발행되면 새 판으로 답한다.
     */
    private List<ConsentDocument> undecided(
            UUID userId, boolean guest, Predicate<String> types, Function<ConsentDocument, Instant> deferUntil) {
        List<ConsentDocument> latest = recentDocuments.withoutBody();
        List<CurrentConsent> current = consents.currentConsentsOf(userId);
        if (undecided(latest, current, guest, types, deferUntil).isEmpty()) {
            return List.of();
        }
        return undecided(consents.listLatestDocuments(), current, guest, types, deferUntil);
    }

    /**
     * 재동의를 미룬 문서는 뺀다. 현황에서는 그 자리에 회원이 결정한 옛 판이 오거나 아무것도 오지 않는데({@link #entryFor}),
     * 어느 쪽이든 미결정에 나올 일이 없다 — 그래서 여기서는 옛 판을 읽지 않는다.
     */
    private List<ConsentDocument> undecided(
            List<ConsentDocument> latest,
            List<CurrentConsent> current,
            boolean guest,
            Predicate<String> types,
            Function<ConsentDocument, Instant> deferUntil) {
        List<ConsentDocument> documents = askedOf(latest, guest);
        Set<UUID> deferred = deferredReconsents(documents, current, guest, deferUntil).documents();
        return ConsentEntry.evaluate(
                        documents.stream().filter(document -> !deferred.contains(document.id())).toList(),
                        events(current))
                .undecidedDocuments().stream()
                .map(ConsentEntry.DocumentDecision::document)
                .filter(document -> types.test(document.type()))
                .toList();
    }

    /**
     * 현재 판과 결정을 함께 읽어 서비스 진입 판정을 계산한다.
     *
     * <p>게스트의 현황에는 필수 문서만 있다. 웹은 이 목록의 {@code privacy} 행의 결정 하나로 계측을 켠다 —
     * 그 값은 <b>현재 판</b>에 대한 결정이다.
     *
     * <p>묻기 시작한 시각 전에는 재동의를 미룬 종류에 새 판 대신 그 회원이 결정한 옛 판을 본문까지 올린다. 그 판만
     * 따로 읽는다. 그 종류가 처음 나와 옛 판이 없으면 그 문서를 싣지 않는다. 묻기 시작하면 새 판이 미결정으로 올라, 막는
     * 시각 전이라 게이트가 통과시켜도 앱이 결정을 묻는다.
     */
    public ConsentEntry entryFor(UUID userId, boolean guest) {
        List<ConsentDocument> documents = askedOf(consents.listLatestDocuments(), guest);
        List<CurrentConsent> current = consents.currentConsentsOf(userId);
        Deferral deferred = deferredReconsents(documents, current, guest, this::askingFrom);
        List<ConsentDocument> shown = new ArrayList<>();
        for (ConsentDocument document : documents) {
            UUID standIn = deferred.standIns().get(document.id());
            if (standIn != null) {
                shown.add(consents.findDocument(standIn));
            } else if (!deferred.documents().contains(document.id())) {
                shown.add(document);
            }
        }
        return ConsentEntry.evaluate(shown, events(current));
    }

    private static List<ConsentDocument> askedOf(List<ConsentDocument> latest, boolean guest) {
        return guest ? latest.stream().filter(ConsentDocument::required).toList() : latest;
    }

    private static List<ConsentEvent> events(List<CurrentConsent> current) {
        return current.stream().map(CurrentConsent::event).toList();
    }

    /**
     * {@code deferUntil} 이 정한 시각 전에는 이 사람에게 그 현재 판을 아직 묻지 않은 것으로 본다. 묻는 쪽(현황·
     * {@code /pending}·로그인)은 {@link #askingFrom}을, 게이트는 {@link #gatingFrom}을 넘긴다 — 그래서 그 사이에는 결정을
     * 묻되 막지 않는다. 미루는 갈래는 둘이다.
     *
     * <ul>
     *   <li>그 종류의 옛 판을 결정했다 — 새 판 대신 <b>그 사람이 결정한 가장 최근 판</b>으로 판정한다.</li>
     *   <li>회원이 그 종류에 기록이 하나도 없고, 그 문서를 묻기 시작하기 전에 가입했다 — 그 종류가 처음 나온 것이라 대신 설
     *       옛 판이 없어 판정에서 뺀다. 게스트는 기능을 처음 쓸 때 그 기능의 문서를 결정하므로(account.guest) 이 갈래가
     *       없다.</li>
     * </ul>
     *
     * 새 판에 이미 결정한 사람과 묻기 시작한 뒤 가입한 회원(가입할 때 모든 현재 판을 결정한다)은 그대로다. 시각이 지나면
     * 미루는 것이 저절로 사라진다.
     */
    private Deferral deferredReconsents(
            List<ConsentDocument> documents,
            List<CurrentConsent> current,
            boolean guest,
            Function<ConsentDocument, Instant> deferUntil) {
        Instant now = clock.instant();
        Instant memberSince = guest ? null : signedUpAt(current);
        Set<UUID> deferred = new HashSet<>();
        Map<UUID, UUID> standIns = new HashMap<>();
        for (ConsentDocument document : documents) {
            if (!now.isBefore(deferUntil.apply(document))
                    || current.stream().anyMatch(consent -> consent.event().documentId().equals(document.id()))) {
                continue;
            }
            ConsentEvent previous = null;
            for (CurrentConsent consent : current) {
                if (!consent.documentType().equals(document.type()) || !consent.decided()) {
                    continue;
                }
                if (previous == null || consent.event().occurredAt().isAfter(previous.occurredAt())) {
                    previous = consent.event();
                }
            }
            if (previous != null) {
                deferred.add(document.id());
                standIns.put(document.id(), previous.documentId());
            } else if (memberSince != null
                    && memberSince.isBefore(askingFrom(document))
                    && current.stream().noneMatch(consent -> consent.documentType().equals(document.type()))) {
                deferred.add(document.id());
            }
        }
        return new Deferral(deferred, standIns);
    }

    /**
     * 회원의 가입 시각. 가입 제출이 계정과 모든 현재 판의 결정을 한 트랜잭션·한 시각에 남기므로 가장 이른 결정 시각이
     * 가입 시각이다. 기록이 없으면 {@code null}.
     */
    private static Instant signedUpAt(List<CurrentConsent> current) {
        return current.stream().map(consent -> consent.event().occurredAt()).min(Instant::compareTo).orElse(null);
    }

    /** 미룬 현재 판들. 그 가운데 옛 판이 대신 서는 것은 {@code standIns}(현재 판 id → 옛 판 id)에 있다. */
    private record Deferral(Set<UUID> documents, Map<UUID, UUID> standIns) {
    }

    /** 기존 회원에게 새 판을 묻기 시작하는 시각. manifest 의 {@code reconsentFrom}, 없으면 발행 시각이다. */
    private Instant askingFrom(ConsentDocument document) {
        Instant from = schedule.reconsentFrom(document.type(), document.version());
        return from != null ? from : document.publishedAt();
    }

    /** 게이트가 새 판으로 막기 시작하는 시각. 묻기 시작한 뒤 {@link #GATE_AFTER_ASKING} 이다. */
    private Instant gatingFrom(ConsentDocument document) {
        return askingFrom(document).plus(GATE_AFTER_ASKING);
    }

    /** 게이트는 막기 시작하는 시각까지 옛 판으로 판정한다. */
    @Override
    public List<Document> undecidedFor(UUID userId) {
        return gateDocuments(undecided(userId, false, type -> true, this::gatingFrom));
    }

    @Override
    public List<Document> undecidedAmong(UUID userId, boolean guest, Set<String> documentTypes) {
        return gateDocuments(undecided(userId, guest, documentTypes::contains, this::gatingFrom));
    }

    private static List<Document> gateDocuments(List<ConsentDocument> documents) {
        return documents.stream()
                .map(document -> new Document(
                        document.id(),
                        document.type(),
                        document.version(),
                        document.title(),
                        document.body(),
                        document.required(),
                        document.publishedAt()))
                .toList();
    }

    @Override
    public List<PendingConsent> pendingFor(UUID userId) {
        return pendingDocuments(userId).stream().map(ConsentService::pending).toList();
    }

    @Override
    public List<PendingConsent> currentDocuments() {
        return latestDocuments().stream().map(ConsentService::pending).toList();
    }

    @Override
    public String currentVersionOf(String type) {
        return recentDocuments.withoutBody().stream()
                .filter(document -> document.type().equals(type))
                .map(ConsentDocument::version)
                .findFirst()
                .orElse(null);
    }

    /**
     * 가입 제출의 결정 묶음을 확인한다. 현재 판 <b>모든</b> 문서의 결정이 담겨 있어야 한다 —
     * 선택 문서도 빠지면 안 된다. 그래야 가입한 순간 미결정이 하나도 없다.
     */
    @Override
    public List<AcceptedConsent> acceptSignupDecisions(List<SignupDecision> decisions) {
        Map<UUID, ConsentDocument> current = currentById();
        List<AcceptedConsent> accepted = new ArrayList<>();
        Set<UUID> decided = new HashSet<>();
        for (SignupDecision decision : decisions) {
            ConsentDocument document = currentDocument(decision.documentId(), current);
            requireAllowed(document, decision.action());
            if (decided.add(document.id())) {
                accepted.add(new AcceptedConsent(document.id(), decision.action()));
            }
        }
        if (!decided.containsAll(current.keySet())) {
            throw new ApiException(422, "consent_decisions_incomplete");
        }
        return accepted;
    }

    /**
     * 문서 하나에 대한 결정을 쌓는다. 덮어쓰지 않는다 — 지금 결정은 그 판의 마지막 한 줄이다.
     *
     * <p>지금 결정과 같은 결정이 다시 오면 <b>행을 늘리지 않고</b> 이미 있는 행을 돌려준다. 여러
     * 문서를 차례로 보내다 끊긴 앱이 처음부터 다시 보내도 증빙이 부풀지 않는다.
     *
     * <p>게스트의 결정에는 규칙이 둘 더 있다 (account.guest).
     *
     * <ul>
     *   <li>선택 문서는 회원에게만 묻는다 — 게스트가 보내면 403 {@code member_only}.</li>
     *   <li>게스트의 <b>첫</b> 동의에는 "만 14세 이상이에요" 확인이 실려야 한다. 게스트는 생년월일을 내지
     *       않으므로 이것이 만 14세 미만을 거르는 유일한 장치다. 확인한 시각을 {@code users} 행에 남기고,
     *       그 뒤로는 다시 묻지 않는다.</li>
     * </ul>
     */
    public Recorded record(
            UUID userId, String rawDocumentId, String action, boolean guest, boolean ageConfirmed) {
        Map<UUID, ConsentDocument> current = currentById();
        ConsentDocument document = currentDocument(rawDocumentId, current);
        if (guest && !document.required()) {
            throw new ApiException(403, "member_only");
        }
        requireAllowed(document, action);
        if (guest && !consents.ageConfirmed(userId)) {
            if (!ageConfirmed) {
                throw new ApiException(422, "age_confirmation_required");
            }
            consents.confirmAge(userId, clock.instant());
        }
        ConsentEvent last = consents.currentConsentsOf(userId).stream()
                .map(CurrentConsent::event)
                .filter(consent -> consent.documentId().equals(document.id()))
                .findFirst()
                .orElse(null);
        if (last != null && last.action().equals(action)) {
            return new Recorded(last, false);
        }
        return new Recorded(consents.record(userId, document.id(), action, clock.instant()), true);
    }

    /** 결정을 적는 자리는 방금 화면에 보인 새 판도 받아야 하므로 기억해 둔 목록을 쓰지 않는다. */
    private Map<UUID, ConsentDocument> currentById() {
        return consents.listLatestDocumentsWithoutBody().stream()
                .collect(Collectors.toMap(ConsentDocument::id, Function.identity()));
    }

    /**
     * 가리키는 문서가 없으면 404, 있는데 현재 판이 아니면 409 다. 식별자가 UUID 형태가 아닌 것도
     * <b>같은 404</b> 로 답한다 — 형태만으로 실재 여부를 알려주지 않는다.
     */
    private ConsentDocument currentDocument(String rawDocumentId, Map<UUID, ConsentDocument> current) {
        UUID documentId;
        try {
            documentId = UUID.fromString(rawDocumentId);
        } catch (IllegalArgumentException notAUuid) {
            throw new ApiException(404, "consent_document_not_found", notAUuid);
        }
        ConsentDocument document = current.get(documentId);
        if (document != null) {
            return document;
        }
        if (consents.findDocument(documentId) == null) {
            throw new ApiException(404, "consent_document_not_found");
        }
        throw new ApiException(409, "consent_document_outdated");
    }

    /** 필수 동의를 거두는 길은 탈퇴뿐이다. */
    private static void requireAllowed(ConsentDocument document, String action) {
        if (document.required() && "declined".equals(action)) {
            throw new ApiException(422, "required_consent_cannot_be_declined");
        }
    }

    private static PendingConsent pending(ConsentDocument document) {
        return new PendingConsent(
                document.id(),
                document.type(),
                document.version(),
                document.title(),
                document.body(),
                document.required(),
                document.publishedAt());
    }

    /** @param created 새 행을 쌓았는가. 같은 결정의 재전송이면 {@code false} */
    public record Recorded(ConsentEvent event, boolean created) {
    }
}

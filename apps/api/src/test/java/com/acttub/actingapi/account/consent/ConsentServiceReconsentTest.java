package com.acttub.actingapi.account.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AgeConfirmation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 새 판은 발행 즉시 현재 판이고, 기존 회원에게는 reconsentFrom(없으면 발행 시각)부터 묻고 그 3주 뒤부터 게이트가
 * 막는다.
 */
class ConsentServiceReconsentTest {
    private static final Instant FROM = Instant.parse("2026-10-31T15:00:00Z");
    /** 묻기 시작한 뒤 3주. */
    private static final Instant GATE_FROM = FROM.plus(Duration.ofDays(21));
    private static final Instant PUBLISHED = Instant.parse("2026-10-27T00:00:00Z");
    private static final Instant DECIDED = Instant.parse("2026-09-01T00:00:00Z");
    private static final UUID USER = UUID.randomUUID();

    private final ConsentDocument termsV0 = doc("terms", "v0", true);
    private final ConsentDocument termsV1 = doc("terms", "v1", true);
    private final ConsentDocument termsV2 = doc("terms", "v2", true);
    private final ConsentDocument retentionV1 = doc("retention", "v1", false);
    private final ConsentDocument retentionV2 = doc("retention", "v2", false);
    private final UserConsentJpaRepository decisions = mock(UserConsentJpaRepository.class);
    private final AgeConfirmation ages = mock(AgeConfirmation.class);
    private final ConsentDocumentJpaRepository repository = mock(ConsentDocumentJpaRepository.class);
    private final List<CurrentConsent> current = new ArrayList<>();

    private static ConsentDocument doc(String type, String version, boolean required) {
        return new ConsentDocument(UUID.randomUUID(), type, version, type, "body", required, PUBLISHED);
    }

    /** 저장소의 본문 없는 목록. 판정에 쓰는 칸은 본문이 있는 목록과 같다. */
    private static ConsentDocument withoutBody(ConsentDocument document) {
        return new ConsentDocument(document.id(), document.type(), document.version(), document.title(), null,
                document.required(), document.publishedAt());
    }

    private ConsentService service(Instant now, ConsentDocument... latest) {
        List<ConsentDocument> documents = latest.length == 0 ? List.of(termsV2) : List.of(latest);
        when(repository.listLatestDocuments()).thenReturn(documents);
        when(repository.listLatestDocumentsWithoutBody())
                .thenReturn(documents.stream().map(ConsentServiceReconsentTest::withoutBody).toList());
        when(decisions.currentConsentsOf(USER)).thenReturn(current);
        for (ConsentDocument document : List.of(termsV0, termsV1, termsV2, retentionV1, retentionV2)) {
            when(repository.findDocument(document.id())).thenReturn(document);
        }
        DeployedReconsentSchedule schedule = mock(DeployedReconsentSchedule.class);
        when(schedule.reconsentFrom(any(), eq("v2"))).thenReturn(FROM);
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        return new ConsentService(
                repository, decisions, ages,
                new RecentConsentDocuments(repository, clock, Duration.ZERO),
                mock(DeployedConsentNotices.class), clock, schedule);
    }

    private void decided(ConsentDocument document) {
        decided(document, "granted", DECIDED);
    }

    private void decided(ConsentDocument document, String action, Instant at) {
        current.add(new CurrentConsent(
                new ConsentEvent(UUID.randomUUID(), USER, document.id(), action, at),
                document.type(),
                document.required()));
    }

    @Test
    @DisplayName("재동의 시각 전: v1에 동의한 기존 회원은 v2를 다시 묻지 않고 설정 화면에는 v1 결정이 보인다")
    void existingMemberIsNotAskedBeforeTheReconsentTime() {
        decided(termsV1);
        ConsentService service = service(FROM.minusSeconds(1));

        ConsentEntry entry = service.entryFor(USER, false);

        assertThat(entry.status()).isEqualTo(ConsentEntry.Status.ALLOWED);
        assertThat(service.pendingDocuments(USER)).isEmpty();
        assertThat(service.undecidedFor(USER)).isEmpty();
        assertThat(entry.documents()).singleElement().satisfies(decision -> {
            assertThat(decision.document()).as("옛 판을 본문까지 올린다").isEqualTo(termsV1);
            assertThat(decision.currentDecision()).isNotNull();
        });
    }

    @Test
    @DisplayName("묻기 시작한 뒤 3주 동안: 동의 현황·/pending·로그인은 v2를 묻고, 동의 확인은 v1 결정으로 통과시킨다")
    void forThreeWeeksAfterAskingTheEntryAsksButTheGatePasses() {
        decided(termsV1);

        for (Instant now : List.of(FROM, GATE_FROM.minusSeconds(1))) {
            ConsentService service = service(now);

            ConsentEntry entry = service.entryFor(USER, false);
            assertThat(entry.status()).as("%s", now).isEqualTo(ConsentEntry.Status.DECISION_REQUIRED);
            assertThat(entry.undecidedDocuments())
                    .extracting(ConsentEntry.DocumentDecision::document)
                    .containsExactly(termsV2);
            assertThat(service.pendingDocuments(USER)).containsExactly(termsV2);
            assertThat(service.pendingFor(USER)).extracting(pending -> pending.id()).containsExactly(termsV2.id());
            assertThat(service.undecidedFor(USER)).as("%s", now).isEmpty();
            assertThat(service.undecidedAmong(USER, false, java.util.Set.of("terms"))).isEmpty();
        }
    }

    @Test
    @DisplayName("묻기 시작한 뒤 3주가 되면 동의 확인도 v2로 판정해 막고, 그 목록에는 본문이 실린다")
    void threeWeeksAfterAskingTheGateAsksForTheNewVersion() {
        decided(termsV1);

        ConsentService service = service(GATE_FROM);

        assertThat(service.undecidedFor(USER)).singleElement().satisfies(document -> {
            assertThat(document.id()).isEqualTo(termsV2.id());
            assertThat(document.body()).isEqualTo("body");
        });
        assertThat(service.undecidedAmong(USER, false, java.util.Set.of("terms")))
                .extracting(document -> document.id()).containsExactly(termsV2.id());
    }

    @Test
    @DisplayName("reconsentFrom 이 없는 새 판은 발행 시각부터 묻고, 발행 3주 뒤부터 막는다")
    void withoutReconsentFromItAsksFromPublishingAndGatesThreeWeeksLater() {
        ConsentDocument retentionV3 = doc("retention", "v3", false);
        decided(retentionV1, "declined", DECIDED);
        Instant gate = PUBLISHED.plus(Duration.ofDays(21));

        ConsentService justPublished = service(PUBLISHED, retentionV3);
        assertThat(justPublished.entryFor(USER, false).status()).isEqualTo(ConsentEntry.Status.DECISION_REQUIRED);
        assertThat(justPublished.pendingDocuments(USER)).containsExactly(retentionV3);
        assertThat(justPublished.undecidedFor(USER)).isEmpty();

        ConsentService almost = service(gate.minusSeconds(1), retentionV3);
        assertThat(almost.undecidedFor(USER)).isEmpty();

        ConsentService gated = service(gate, retentionV3);
        assertThat(gated.undecidedFor(USER)).extracting(document -> document.id()).containsExactly(retentionV3.id());
    }

    @Test
    @DisplayName("처음 나온 종류(reconsentFrom 없음)는 그 전에 가입한 회원에게 발행 시각부터 묻고, 발행 3주 뒤부터 막는다")
    void aNewTypeIsAskedFromPublishingAndGatedThreeWeeksLaterForEarlierMembers() {
        ConsentDocument dataSharingV1 = doc("data_sharing", "v1", false);
        decided(termsV2, "granted", DECIDED);

        ConsentService justPublished = service(PUBLISHED, termsV2, dataSharingV1);
        ConsentEntry entry = justPublished.entryFor(USER, false);
        assertThat(entry.status()).isEqualTo(ConsentEntry.Status.DECISION_REQUIRED);
        assertThat(entry.undecidedDocuments())
                .extracting(ConsentEntry.DocumentDecision::document)
                .containsExactly(dataSharingV1);
        assertThat(justPublished.pendingDocuments(USER)).containsExactly(dataSharingV1);
        assertThat(justPublished.pendingFor(USER)).extracting(pending -> pending.id()).containsExactly(dataSharingV1.id());
        assertThat(justPublished.undecidedFor(USER)).isEmpty();

        Instant gate = PUBLISHED.plus(Duration.ofDays(21));
        assertThat(service(gate.minusSeconds(1), termsV2, dataSharingV1).undecidedFor(USER)).isEmpty();
        assertThat(service(gate, termsV2, dataSharingV1).undecidedFor(USER))
                .extracting(document -> document.id())
                .containsExactly(dataSharingV1.id());
    }

    @Test
    @DisplayName("처음 나온 종류에 reconsentFrom 이 있으면 그 전에 가입한 회원에게 그 전에는 보이지도 묻지도 않고, 그때부터 묻고 3주 뒤 막는다")
    void aNewTypeWithReconsentFromIsHiddenUntilThenForEarlierMembers() {
        ConsentDocument dataSharingV2 = doc("data_sharing", "v2", false);
        decided(termsV2, "granted", DECIDED);

        ConsentService before = service(FROM.minusSeconds(1), termsV2, dataSharingV2);
        ConsentEntry entry = before.entryFor(USER, false);
        assertThat(entry.status()).isEqualTo(ConsentEntry.Status.ALLOWED);
        assertThat(entry.documents()).extracting(ConsentEntry.DocumentDecision::document).containsExactly(termsV2);
        assertThat(before.pendingDocuments(USER)).isEmpty();
        assertThat(before.undecidedFor(USER)).isEmpty();

        ConsentService asking = service(FROM, termsV2, dataSharingV2);
        assertThat(asking.pendingDocuments(USER)).containsExactly(dataSharingV2);
        assertThat(asking.undecidedFor(USER)).isEmpty();

        assertThat(service(GATE_FROM, termsV2, dataSharingV2).undecidedFor(USER))
                .extracting(document -> document.id())
                .containsExactly(dataSharingV2.id());
    }

    @Test
    @DisplayName("처음 나온 종류를 묻기 시작한 뒤 가입한 회원에게 그 결정이 빠져 있으면 3주를 기다리지 않고 바로 막는다")
    void aMemberWhoSignedUpAfterAskingIsNotDeferred() {
        ConsentDocument dataSharingV1 = doc("data_sharing", "v1", false);
        decided(termsV2, "granted", PUBLISHED.plusSeconds(60));

        ConsentService service = service(PUBLISHED.plusSeconds(120), termsV2, dataSharingV1);

        assertThat(service.undecidedFor(USER)).extracting(document -> document.id()).containsExactly(dataSharingV1.id());
    }

    @Test
    @DisplayName("게스트에게는 처음 나온 종류를 미루지 않는다 — 기능을 처음 쓸 때 그 기능의 문서를 결정한다(account.guest)")
    void guestsAreNotDeferredForANewType() {
        ConsentDocument aiAnalysisV1 = doc("ai_analysis", "v1", true);
        decided(termsV2, "granted", DECIDED);

        ConsentService service = service(PUBLISHED, termsV2, aiAnalysisV1);

        assertThat(service.undecidedAmong(USER, true, java.util.Set.of("ai_analysis")))
                .extracting(document -> document.id())
                .containsExactly(aiAnalysisV1.id());
        assertThat(service.entryFor(USER, true).undecidedDocuments())
                .extracting(ConsentEntry.DocumentDecision::document)
                .containsExactly(aiAnalysisV1);
        assertThat(service.undecidedAmong(USER, false, java.util.Set.of("ai_analysis")))
                .as("같은 기록의 회원이면 3주를 미룬다")
                .isEmpty();
    }

    @Test
    @DisplayName("그 종류에 결정이 없는 사람(새 가입 등)은 3주를 기다리지 않고 현재 판 v2를 묻고 막는다")
    void aPersonWithNoDecisionIsAskedAndGatedImmediately() {
        ConsentService service = service(FROM);

        assertThat(service.pendingDocuments(USER)).containsExactly(termsV2);
        assertThat(service.undecidedFor(USER)).extracting(document -> document.id()).containsExactly(termsV2.id());
    }

    @Test
    @DisplayName("재동의 시각 전에도 아직 약관에 결정이 없는 사람에게는 현재 판 v2를 묻는다")
    void aPersonWithNoDecisionIsAskedForTheCurrentVersionImmediately() {
        ConsentService service = service(FROM.minusSeconds(1));

        assertThat(service.pendingDocuments(USER)).containsExactly(termsV2);
    }

    @Test
    @DisplayName("재동의 시각 전에 v2에 동의한 사람은 v2 결정이 그대로 보인다")
    void aMemberWhoAlreadyDecidedV2KeepsIt() {
        decided(termsV2);

        ConsentService service = service(FROM.minusSeconds(1));

        assertThat(service.entryFor(USER, false).documents()).singleElement()
                .satisfies(decision -> assertThat(decision.document().version()).isEqualTo("v2"));
        assertThat(service.pendingDocuments(USER)).isEmpty();
    }

    @Test
    @DisplayName("옛 판을 여럿 결정했으면 가장 나중에 결정한 판이 보인다")
    void theLatestDecidedOldVersionStandsIn() {
        decided(termsV1, "granted", DECIDED);
        decided(termsV0, "granted", DECIDED.plusSeconds(60));

        ConsentService service = service(FROM.minusSeconds(1));

        assertThat(service.entryFor(USER, false).documents()).singleElement()
                .satisfies(decision -> assertThat(decision.document()).isEqualTo(termsV0));
        assertThat(service.pendingDocuments(USER)).isEmpty();
    }

    @Test
    @DisplayName("옛 필수 판의 거절은 결정이 아니라 미루지 않는다. 옛 선택 판의 거절은 결정이라 미룬다")
    void onlyDecisionsOfTheOldVersionDefer() {
        decided(termsV1, "declined", DECIDED);
        decided(retentionV1, "declined", DECIDED);

        ConsentService service = service(FROM.minusSeconds(1), termsV2, retentionV2);

        assertThat(service.pendingDocuments(USER)).containsExactly(termsV2);
        assertThat(service.entryFor(USER, false).documents())
                .extracting(ConsentEntry.DocumentDecision::document)
                .containsExactly(termsV2, retentionV1);
    }

    @Test
    @DisplayName("게스트는 필수 문서만 보고, 재동의를 미루는 규칙은 같다")
    void guestsSeeOnlyRequiredDocumentsWithTheSameDeferral() {
        decided(termsV1);

        ConsentService service = service(FROM.minusSeconds(1), termsV2, retentionV2);

        assertThat(service.pendingDocuments(USER, true)).isEmpty();
        assertThat(service.entryFor(USER, true).documents())
                .extracting(ConsentEntry.DocumentDecision::document)
                .containsExactly(termsV1);
        assertThat(service.undecidedAmong(USER, true, java.util.Set.of("terms"))).isEmpty();
    }

    @Test
    @DisplayName("동의 확인은 동의 기록이 몇 개든 기록 한 번, 본문 없는 문서 목록 한 번만 읽는다")
    void theGateReadsTheSameNumberOfTimesWhateverTheHistory() {
        decided(termsV1);
        for (int i = 0; i < 12; i++) {
            decided(doc("retention", "v0-" + i, false), "declined", DECIDED.plusSeconds(i));
        }
        ConsentService service = service(FROM.minusSeconds(1), termsV2, retentionV2);

        assertThat(service.undecidedFor(USER)).isEmpty();

        verify(decisions).currentConsentsOf(USER);
        verify(repository).listLatestDocumentsWithoutBody();
        verifyNoMoreInteractions(repository, decisions, ages);
    }

    @Test
    @DisplayName("동의 상태 화면은 기록 수와 상관없이 미룬 종류의 옛 판 하나만 더 읽는다")
    void theEntryReadsOnlyTheStandInVersion() {
        decided(termsV1);
        for (int i = 0; i < 12; i++) {
            decided(doc("privacy", "v0-" + i, true), "granted", DECIDED.plusSeconds(i));
        }
        ConsentService service = service(FROM.minusSeconds(1));

        service.entryFor(USER, false);

        verify(repository).listLatestDocuments();
        verify(decisions).currentConsentsOf(USER);
        verify(repository).findDocument(termsV1.id());
        verifyNoMoreInteractions(repository, decisions, ages);
    }
}

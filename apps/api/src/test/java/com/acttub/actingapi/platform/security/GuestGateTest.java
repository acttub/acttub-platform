package com.acttub.actingapi.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import com.acttub.actingapi.platform.schema.UserStatus;
import com.acttub.actingapi.platform.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * 게스트의 게이트 — 회원의 규칙과 <b>다른 규칙</b>이다(ADR-028). 그 기능의 문서만 보고, 프로필은 보지 않고,
 * 어느 기능에도 속하지 않는 경로는 회원 전용이다.
 *
 * <p>"리딩부터 시작하면 시트에 둘만 나오고, 이어서 연습을 시작하면 AI 분석 동의 하나만"은 기능의 문서 집합과
 * 그 집합으로 거르는 규칙으로 여기서 보고, 리딩 경로의 HTTP 는 {@code ReadingScriptIT} 가 본다.
 */
class GuestGateTest {
    private static final PendingConsentGate.Document TERMS = document("terms", true);
    private static final PendingConsentGate.Document PRIVACY = document("privacy", true);
    private static final PendingConsentGate.Document AI_ANALYSIS = document("ai_analysis", true);
    private static final PendingConsentGate.Document RETENTION = document("retention", false);

    private final AtomicReference<AuthenticatedUser> current = new AtomicReference<>(
            new AuthenticatedUser(UUID.randomUUID(), null, UserStatus.ACTIVE, true));
    private final AtomicReference<List<PendingConsentGate.Document>> undecided =
            new AtomicReference<>(List.of(TERMS, PRIVACY, AI_ANALYSIS, RETENTION));

    private final AccessGate gate = new AccessGate(
            new CurrentUserService(null, null, null) {
                @Override
                public AuthenticatedUser require(HttpServletRequest request) {
                    return current.get();
                }
            },
            new FixedWindowRateLimiter(() -> 1L),
            new PendingConsentGate() {
                @Override
                public List<Document> undecidedFor(UUID userId) {
                    return undecided.get();
                }

                @Override
                public List<Document> undecidedAmong(UUID userId, boolean guest, Set<String> documentTypes) {
                    // 회원으로 물으면 처음 나온 종류를 3주 미룰 수 있다. 게이트가 게스트를 게스트로 물어야 아래 테스트가 막힌다.
                    if (!guest) {
                        return List.of();
                    }
                    return undecided.get().stream()
                            .filter(document -> documentTypes.contains(document.type()))
                            .toList();
                }
            },
            ignored -> false);

    @Test
    @DisplayName("account.guest: 기능마다 필요한 문서 — 연습은 약관·수집·이용 동의·AI 분석 동의, 리딩은 약관·수집·이용 동의 둘이다")
    void eachFeatureNamesItsDocuments() {
        assertThat(GuestFeature.PRACTICE.requiredDocumentTypes())
                .containsExactlyInAnyOrder("terms", "privacy", "ai_analysis");
        assertThat(GuestFeature.READING.requiredDocumentTypes())
                .as("서버가 대본·음성을 분석하지 않으므로 AI 분석 동의는 없다(ADR-031)")
                .containsExactlyInAnyOrder("terms", "privacy");
    }

    @Test
    @DisplayName("account.guest: 연습의 경로는 연습 기능, 리딩의 경로는 리딩 기능이고, 적지 않은 경로는 어느 기능도 아니다(회원 전용)")
    void routesBelongToAFeatureOrToMembers() {
        for (String path : List.of(
                "/v2/videos", "/v2/videos/intents", "/v2/practices", "/v2/practices/abc/analyze",
                "/v2/coach/start", "/v2/practices", "/v2/practices/abc/note", "/v2/me/memory", "/v2/me/memory/goal",
                "/v2/practice-feedback", "/v2/me/practice-feedback/claim")) {
            assertThat(GuestFeature.of(path)).as(path).isEqualTo(GuestFeature.PRACTICE);
        }
        for (String path : List.of(
                "/v2/reading/scripts", "/v2/reading/scripts/abc", "/v2/reading/scripts/abc/sessions",
                "/v2/reading/sessions/abc/progress", "/v2/reading/lines/abc/memorization")) {
            assertThat(GuestFeature.of(path)).as(path).isEqualTo(GuestFeature.READING);
        }
        for (String path : List.of(
                "/v2/me/profile", "/v2/me/photo", "/v2/me/notification-settings", "/v2/push-tokens",
                "/v2/portfolio", "/v2/guest-transfers", "/v2/challenges", "/v2/something-new")) {
            assertThat(GuestFeature.of(path)).as(path).isNull();
        }
    }

    @Test
    @DisplayName("account.guest: 새 게스트의 연습 요청 — 403 과 빠진 문서 셋. 선택 문서는 묻지 않는다")
    void aNewGuestIsAskedForTheThreePracticeDocuments() {
        assertThatThrownBy(() -> gate.gatedUser(request("/v2/practices")))
                .isInstanceOfSatisfying(ApiException.class, blocked -> {
                    assertThat(blocked.status()).isEqualTo(403);
                    assertThat(blocked).hasMessage("consent_required");
                    assertThat(blocked.extras())
                            .containsEntry("pending_consents", List.of(TERMS, PRIVACY, AI_ANALYSIS));
                });
    }

    @Test
    @DisplayName("account.guest: 리딩부터 시작해 둘에 동의한 게스트가 연습을 시작하면 AI 분석 동의 하나만 나오고, 그것까지 동의하면 프로필 없이 허용된다")
    void onlyTheMissingDocumentsOfThatFeatureAreAsked() {
        undecided.set(List.of(AI_ANALYSIS, RETENTION));

        assertThatThrownBy(() -> gate.gatedUser(request("/v2/coach/start")))
                .isInstanceOfSatisfying(ApiException.class, blocked -> assertThat(blocked.extras())
                        .containsEntry("pending_consents", List.of(AI_ANALYSIS)));

        undecided.set(List.of(RETENTION));

        assertThat(gate.gatedUser(request("/v2/coach/start")))
                .as("선택 문서가 미결정이고 프로필이 없어도 게스트는 통과한다")
                .isEqualTo(current.get());
    }

    @Test
    @DisplayName("웹 유입 게이트는 회원·게스트 모두 현재 privacy만 확인하고 프로필은 보지 않는다")
    void webAttributionGateRequiresOnlyCurrentPrivacy() {
        assertThatThrownBy(() -> gate.privacyConsentedUser(request("/v2/me/web-attribution")))
                .isInstanceOfSatisfying(ApiException.class, blocked -> {
                    assertThat(blocked.status()).isEqualTo(403);
                    assertThat(blocked).hasMessage("consent_required");
                    assertThat(blocked.extras()).containsEntry("pending_consents", List.of(PRIVACY));
                });

        undecided.set(List.of(TERMS, AI_ANALYSIS, RETENTION));
        assertThat(gate.privacyConsentedUser(request("/v2/me/web-attribution")))
                .as("게스트는 프로필 없이 통과한다")
                .isEqualTo(current.get());

        current.set(new AuthenticatedUser(UUID.randomUUID(), null, UserStatus.ACTIVE, false));
        assertThat(gate.privacyConsentedUser(request("/v2/me/web-attribution")))
                .as("회원도 다른 선택 문서·프로필 상태와 무관하게 privacy만 본다")
                .isEqualTo(current.get());
    }

    @Test
    @DisplayName("account.guest: 게스트가 회원 전용 기능을 부르면 403 member_only, 회원이 게스트 전용을 부르면 403 guest_only")
    void membersAndGuestsAreKeptOutOfEachOthersFeatures() {
        undecided.set(List.of());
        for (String path : List.of("/v2/push-tokens", "/v2/guest-transfers", "/v2/me/notification-settings")) {
            assertThatThrownBy(() -> gate.gatedUser(request(path)))
                    .as(path)
                    .isInstanceOfSatisfying(ApiException.class, blocked -> {
                        assertThat(blocked.status()).isEqualTo(403);
                        assertThat(blocked).hasMessage("member_only");
                    });
        }
        assertThatThrownBy(() -> gate.consentedUser(request("/v2/me/profile")))
                .isInstanceOfSatisfying(ApiException.class, blocked -> assertThat(blocked).hasMessage("member_only"));
        assertThat(gate.guestUser(request("/v2/guest/transfer-code"))).isEqualTo(current.get());

        current.set(new AuthenticatedUser(UUID.randomUUID(), null, UserStatus.ACTIVE, false));
        assertThatThrownBy(() -> gate.guestUser(request("/v2/guest/transfer-code")))
                .isInstanceOfSatisfying(ApiException.class, blocked -> {
                    assertThat(blocked.status()).isEqualTo(403);
                    assertThat(blocked).hasMessage("guest_only");
                });
    }

    @Test
    @DisplayName("account.guest: 이관 코드 받기는 게스트 전용 자리이고 그 밖의 표는 회원과 같다")
    void theInterceptorSendsTheTransferCodeRouteToTheGuestOnlyGate() {
        assertThat(ConsentGateInterceptor.gateFor("POST", "/v2/guest/transfer-code"))
                .isEqualTo(ConsentGateInterceptor.Gate.GUEST_ONLY);
        assertThat(ConsentGateInterceptor.gateFor("POST", "/v2/guest-transfers"))
                .isEqualTo(ConsentGateInterceptor.Gate.FULL);
        assertThat(ConsentGateInterceptor.gateFor("POST", "/v2/auth/guest"))
                .isEqualTo(ConsentGateInterceptor.Gate.NONE);
        assertThat(ConsentGateInterceptor.gateFor("GET", "/v2/consents/entry"))
                .isEqualTo(ConsentGateInterceptor.Gate.NONE);
    }

    @Test
    @DisplayName("account.guest: 시간당으로 세는 창은 한 시간이 지나야 다시 열린다")
    void theLimiterCountsByTheHour() {
        AtomicLong now = new AtomicLong();
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(now::get);
        for (int created = 0; created < 10; created++) {
            assertThat(limiter.allow("guest-ip:1.1.1.1", 10, Duration.ofHours(1))).isTrue();
        }
        now.set(Duration.ofMinutes(59).toNanos());
        assertThat(limiter.allow("guest-ip:1.1.1.1", 10, Duration.ofHours(1))).as("열한 번째").isFalse();
        now.set(Duration.ofHours(1).toNanos());
        assertThat(limiter.allow("guest-ip:1.1.1.1", 10, Duration.ofHours(1))).isTrue();
    }

    @Test
    @DisplayName("account.guest: 틀린 시도의 자리는 평가 전에 잡고, 되돌려 준 자리는 다시 쓸 수 있다. 창이 넘어간 뒤의 되돌림은 새 창을 깎지 않는다")
    void wrongAttemptSlotsAreReservedBeforeEvaluationAndCanBeGivenBack() {
        AtomicLong now = new AtomicLong();
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(now::get);
        List<FixedWindowRateLimiter.Reservation> held = new ArrayList<>();
        for (int attempt = 0; attempt < 5; attempt++) {
            held.add(limiter.reserve("wrong:member", 5));
        }
        assertThat(held).doesNotContainNull();
        assertThat(limiter.reserve("wrong:member", 5)).as("평가 중인 시도도 자리를 차지한다").isNull();
        assertThat(limiter.reserve("wrong:other", 5)).isNotNull();

        held.get(0).release();
        held.get(0).release();
        assertThat(limiter.reserve("wrong:member", 5)).as("두 번 되돌려도 자리는 하나만 돌아온다").isNotNull();
        assertThat(limiter.reserve("wrong:member", 5)).isNull();

        now.set(Duration.ofMinutes(1).toNanos());
        FixedWindowRateLimiter.Reservation fresh = limiter.reserve("wrong:member", 1);
        assertThat(fresh).as("새 창").isNotNull();
        held.get(1).release();
        assertThat(limiter.reserve("wrong:member", 1)).as("옛 창의 되돌림은 새 창의 수를 줄이지 않는다").isNull();
    }

    private static HttpServletRequest request(String path) {
        return new MockHttpServletRequest("POST", path);
    }

    private static PendingConsentGate.Document document(String type, boolean required) {
        return new PendingConsentGate.Document(
                UUID.randomUUID(), type, "v1", type, "본문", required, Instant.parse("2026-10-01T00:00:00Z"));
    }
}

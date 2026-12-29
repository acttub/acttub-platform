package com.acttub.actingapi.platform.web;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.acttub.actingapi.support.MainSources;
import org.junit.jupiter.api.Test;

/**
 * 오류 계약의 드리프트 방어선.
 *
 * <p><b>계약 하네스의 {@code --check-manifest} 를 옮겨 온 것이다</b>(SOMA-403 2단계). 하네스는
 * 파이썬 소스에서 오류 발생 지점을 뽑아 실행 manifest 와 대조하고, <b>연결되지 않은 지점이 하나라도
 * 있으면 실패했다.</b> 그 하네스는 4단계에서 사라졌으므로 <b>지금 이 방어선은 여기 하나뿐이다</b> —
 * 이 표가 느슨해지면 새 오류를 테스트 없이 넣어도 아무도 모르게 된다.
 *
 * <p>표에 없는 {@code new ApiException} 이 생기면 {@link #everySiteInTheSourceIsInTheTable} 이,
 * 사라진 지점이 표에 남아 있으면 {@link #everyRowStillExistsInTheSource} 가, 커버한다고 적어 둔
 * 테스트가 없어지면 {@link #everyNamedTestClassExists} 가 실패한다.
 *
 * <h2>이 검사가 보지 못하는 것</h2>
 *
 * <ul>
 *   <li><b>호출이 빠진 것</b> — {@code AuthenticatedUser.requireUsable} 처럼 한 자리에서 만든
 *       예외를 여러 경로가 부를 때, 한 경로가 부르기를 그만두어도 지점 수는 그대로다. 그래서
 *       경로별 단언이 따로 필요하다({@code AccountStatusContractIT} 가 그 이유를 적어 두었다).
 *   <li><b>같은 예외를 만드는 헬퍼</b> — {@code ProfileService.require()} 는 소스에
 *       {@code new} 가 하나지만 그것을 부르는 연산은 셋이다.
 *   <li><b>422 검증 오류</b> — {@code ApiValidationException} 과 Bean Validation 메시지는
 *       상수가 어노테이션 기본값이나 호출 인자 안에 흩어져 있어 표로 세지 않는다. 지키는 것은
 *       {@code ValidationErrorContractIT}(형상 + 실물 {@code value must not be blank}) ·
 *       {@code AccountProfileIT}({@code name …}) 다.
 * </ul>
 *
 * <p>표는 {@code new ApiException} 과, {@code ApiErrorAdvice} 가 예외를 거치지 않고 응답을 직접
 * 만드는 {@code return body(…)} 를 함께 센다. 후자를 빼면 <b>503 {@code storage_not_configured}
 * 가 검사 밖에 남는다</b> — 그 자리는 스토리지가 없는 기동에서만 드러나 평소에는 보이지 않는다.
 */
class ErrorContractInventoryTest {

    private static final String PACKAGE_PREFIX = "com.acttub.actingapi.";

    /** 예외를 거치지 않고 응답을 직접 만드는 유일한 자리. */
    private static final String ADVICE = "platform.web.ApiErrorAdvice";

    /** 팩토리 안의 위임 생성은 호출 자리가 아니므로 한 번 더 세지 않는다. */
    private static final String API_EXCEPTION = "platform.web.ApiException";

    /** detail 이 리터럴이 아닌 지점(예: {@code exception.getMessage()})의 표기. */
    private static final String DYNAMIC = "<동적>";

    /** 상태코드가 리터럴이 아닌 지점(예: {@code error.getStatusCode().value()})의 표기. */
    private static final String DYNAMIC_STATUS = "<동적 상태>";

    private record Coverage(int occurrences, String testClass, String exclusion) {
    }

    /**
     * 지점 → 그것을 지키는 테스트. 키는 {@code 소유 클래스|상태코드|detail} 이고, 값의
     * {@code occurrences} 는 <b>그 클래스가 그 예외를 직접 만드는 횟수</b>다.
     *
     * <p>📌 <b>횟수를 세는 이유</b> — 한 연산이 던지던 것을 둘이 던지게 되면 뜻이 갈린다. 실제로
     * 이관 중에 500 이던 자리가 404 로 바뀐 사고가 둘 있었고, 그때 응답 diff 는 0 이었다.
     */
    private static final Map<String, Coverage> EXPECTED = Map.ofEntries(
            // PG 심사 전용 테스트 결제(SOMA-620). 쿠키 세션 전용이라 앱 인증 오류와 겹치지 않는다.
            // 앱 Pro 정기결제(SOMA-818).
            // 앱 스토어 구독 검증·알림(SOMA-818 2단계).
            covered("billing.billing.adapter.web.StoreBillingController|400|invalid_notification", 1,
                    "billing.billing.adapter.web.StoreBillingControllerTest"),
            covered("billing.billing.adapter.web.StoreBillingController|401|unauthorized", 1,
                    "billing.billing.adapter.web.StoreBillingControllerTest"),
            covered("billing.billing.adapter.web.StoreBillingController|429|rate limit exceeded", 1,
                    "billing.billing.adapter.web.StoreBillingControllerTest"),
            covered("billing.billing.adapter.web.StoreBillingController|502|store_upstream_error", 1,
                    "billing.billing.adapter.web.StoreBillingControllerTest"),
            covered("billing.billing.adapter.web.StoreBillingController|503|store_unavailable", 1,
                    "billing.billing.adapter.web.StoreBillingControllerTest"),
            covered("billing.billing.app.StoreBillingService|403|billing_member_required", 1,
                    "billing.billing.app.StoreBillingServiceTest"),
            covered("billing.billing.app.StoreBillingService|404|billing_unavailable", 1,
                    "billing.billing.app.StoreBillingServiceTest"),
            covered("billing.billing.app.StoreBillingService|409|already_subscribed", 1,
                    "billing.billing.app.StoreBillingServiceTest"),
            covered("billing.billing.app.StoreBillingService|502|store_upstream_error", 1,
                    "billing.billing.app.StoreBillingServiceTest"),
            covered("billing.billing.app.StoreBillingService|503|store_unavailable", 1,
                    "billing.billing.app.StoreBillingServiceTest"),
            excluded("billing.billing.adapter.web.BillingController|429|rate limit exceeded", 1,
                    "공용 FixedWindowRateLimiter 의 거절 — 리미터와 다른 컨트롤러의 같은 응답이 단언한다"),
            covered("billing.billing.app.CheckoutService|403|billing_member_required", 1,
                    "billing.billing.app.SubscriptionServiceTest"),
            covered("billing.billing.app.CheckoutService|404|billing_unavailable", 1,
                    "billing.billing.app.SubscriptionServiceTest"),
            covered("billing.billing.app.ProStatus|404|billing_unavailable", 1,
                    "billing.billing.app.SubscriptionServiceTest"),
            covered("billing.billing.app.SubscriptionService|404|billing_unavailable", 1,
                    "billing.billing.app.SubscriptionServiceTest"),
            covered("billing.billing.app.CheckoutService|409|already_subscribed", 2,
                    "billing.billing.app.SubscriptionServiceTest"),
            covered("billing.billing.app.SubscriptionService|409|managed_by_store", 1,
                    "billing.billing.app.SubscriptionServiceTest"),
            covered("billing.billing.app.CheckoutService|409|no_subscription", 1,
                    "billing.billing.app.SubscriptionServiceTest"),
            covered("billing.billing.app.SubscriptionService|409|no_subscription", 2,
                    "billing.billing.app.SubscriptionServiceTest"),
            covered("billing.billing.app.CheckoutService|409|payment_pending", 1,
                    "billing.billing.app.SubscriptionServiceTest"),
            covered("billing.billing.app.CheckoutService|422|invalid_purpose", 1,
                    "billing.billing.app.SubscriptionServiceTest"),
            // 웹 연 구독(SOMA-1068).
            covered("billing.billing.app.CheckoutService|422|invalid_plan", 1,
                    "billing.billing.app.WebYearlyPlanTest"),
            covered("billing.billing.app.CheckoutService|422|plan_unavailable", 1,
                    "billing.billing.app.WebYearlyPlanTest"),
            covered("coaching.practice.app.PracticeService|429|free_daily_coaching_limit", 1,
                    "coaching.practice.app.FreeCoachingLimitTest"),
            // 보상형 광고 확인 콜백(SOMA-1067). 서명이 틀리면 403, Google 공개키를 못 받으면 503(AdMob 이 다시 보낸다).
            covered("coaching.practice.adapter.web.CoachingRewardController|403|invalid_signature", 1,
                    "coaching.practice.adapter.web.CoachingRewardControllerTest"),
            covered("coaching.practice.adapter.web.CoachingRewardController|503|admob_keys_unavailable", 1,
                    "coaching.practice.adapter.web.CoachingRewardControllerTest"),
            covered("reading.reading.app.script.ScriptImportService|403|free_script_limit", 1,
                    "reading.reading.app.script.FreeScriptLimitTest"),
            covered("reading.reading.app.script.ScriptService|403|free_script_limit", 1,
                    "reading.reading.app.script.FreeScriptLimitTest"),
            // 친구 초대(SOMA-865).
            covered("billing.invite.app.InviteService|404|invite_unavailable", 1,
                    "billing.invite.app.InviteServiceTest"),
            covered("billing.invite.app.InviteService|403|invite_member_required", 1,
                    "billing.invite.app.InviteServiceTest"),
            covered("billing.invite.app.InviteService|404|invite_code_not_found", 1,
                    "billing.invite.app.InviteServiceTest"),
            covered("billing.invite.app.InviteService|409|own_invite_code", 1,
                    "billing.invite.app.InviteServiceTest"),
            covered("billing.invite.app.InviteService|409|invite_already_redeemed", 1,
                    "billing.invite.app.InviteServiceTest"),
            covered("billing.invite.app.InviteService|409|invite_window_closed", 1,
                    "billing.invite.app.InviteServiceTest"),
            covered("billing.invite.app.InviteService|403|account_deactivated", 1,
                    "billing.invite.app.InviteServiceTest"),
            excluded("billing.invite.adapter.web.InviteController|429|rate limit exceeded", 1,
                    "공용 FixedWindowRateLimiter 의 거절 — 리미터와 다른 컨트롤러의 같은 응답이 단언한다"),
            covered("billing.billing.adapter.web.PgReviewController|404|pg_review_unavailable", 1,
                    "billing.billing.adapter.web.PgReviewControllerTest"),
            covered("billing.billing.adapter.web.PgReviewController|401|invalid_credentials", 1,
                    "billing.billing.adapter.web.PgReviewControllerTest"),
            covered("billing.billing.adapter.web.PgReviewController|401|pg_review_login_required", 1,
                    "billing.billing.adapter.web.PgReviewControllerTest"),
            covered("billing.billing.adapter.web.PgReviewController|403|origin_not_allowed", 1,
                    "billing.billing.adapter.web.PgReviewControllerTest"),
            covered("billing.billing.adapter.web.PgReviewController|409|checkout_not_allowed", 1,
                    "billing.billing.adapter.web.PgReviewControllerTest"),
            covered("billing.billing.adapter.web.PgReviewController|429|rate limit exceeded", 1,
                    "billing.billing.adapter.web.PgReviewControllerTest"),
            covered("billing.billing.adapter.web.PgReviewController|429|pg_review_session_limit", 1,
                    "billing.billing.adapter.web.PgReviewControllerTest"),
            covered("community.challenge.adapter.db.PostgresChallengeRepository|422|duplicate_challenge", 1,
                    "community.challenge.ChallengeIT"),
            covered("community.challenge.adapter.db.PostgresChallengeRepository|422|challenge_has_entries", 1,
                    "community.challenge.ChallengeIT"),
            covered("community.challenge.adapter.db.PostgresChallengeRepository|422|featured_date_conflict", 1,
                    "community.challenge.ChallengeIT"),
            covered("community.challenge.adapter.db.PostgresChallengeRepository|422|request_fingerprint_mismatch", 2,
                    "community.challenge.ChallengeIT"),
            covered("community.challenge.adapter.db.PostgresChallengeRepository|429|daily_challenge_limit", 1,
                    "community.challenge.ChallengeIT"),
            covered("community.challenge.adapter.db.EntryCards|404|entry_not_found", 1,
                    "community.challenge.EntryShareFrameIT"),
            covered("community.challenge.adapter.db.EntryCards|422|video_not_ready", 1,
                    "community.challenge.EntryShareFrameIT"),
            covered("community.challenge.adapter.db.PostgresEntryRepository|404|challenge_not_found", 2,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.db.PostgresEntryRepository|404|entry_not_found", 7,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.db.PostgresEntryRepository|404|video_not_found", 1,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.db.PostgresEntryRepository|410|cursor_expired", 1,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.db.PostgresEntryRepository|422|challenge_closed", 2,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.db.PostgresEntryRepository|422|duplicate_entry", 1,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.db.PostgresEntryRepository|422|entry_hidden", 1,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.db.PostgresEntryRepository|422|request_fingerprint_mismatch", 1,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.db.PostgresEntryRepository|422|video_not_ready", 2,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.db.PostgresEntryRepository|429|daily_entry_limit", 2,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.web.ChallengeMembers|403|member_only", 1,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.app.EntryService|404|entry_not_found", 1,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.app.EntryService|404|video_not_found", 1,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.adapter.web.PublicEntryController|429|rate limit exceeded", 1,
                    "community.challenge.adapter.web.PublicEntryControllerTest"),
            covered("community.challenge.app.EntryService|422|request_fingerprint_mismatch", 1,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.app.EntryService|422|video_not_ready", 2,
                    "community.challenge.ChallengeEntryIT"),
            covered("community.challenge.app.EntryService|422|video_too_long", 1,
                    "community.challenge.ChallengeEntryIT"),
            // 쓰는 사람 잠금(active, ChallengeIT·ChallengeEntryIT)과 반응하는 사람 잠금(people) 두 곳.
            covered("community.challenge.adapter.db.EntryLocks|403|account_deactivated", 2,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.EntryLocks|404|entry_not_found", 2,
                    "community.challenge.ChallengeReactionIT"),
            // 사람 차단의 한 길. 게시판의 차단 걸기도 이 404 를 받는다(CommunityErrorContractIT).
            covered("community.challenge.adapter.db.PostgresUserBlocking|404|user_not_found", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.app.ReactionService|422|self_block", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresEntryReportRepository|404|challenge_not_found", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresEntryReportRepository|404|comment_not_found", 2,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresEntryReportRepository|404|report_not_found", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresEntryReportRepository|422|report_already_reviewed", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresEntryReportRepository|422|request_fingerprint_mismatch", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresEntryReportRepository|422|self_report", 3,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresEntryReportRepository|429|daily_report_limit", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresReactionRepository|404|comment_not_found", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresReactionRepository|404|entry_not_found", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresReactionRepository|422|request_fingerprint_mismatch", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresReactionRepository|422|self_like", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresReactionRepository|422|self_save", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.db.PostgresReactionRepository|429|daily_comment_limit", 1,
                    "community.challenge.ChallengeReactionIT"),
            covered("community.challenge.adapter.web.EntryController|404|ai_report_not_found", 1,
                    "community.challenge.ChallengeNotificationIT"),
            covered("community.challenge.adapter.media.StorageEntryMedia|422|video_not_ready", 1,
                    "community.challenge.adapter.media.StorageEntryMediaTest"),
            covered("community.challenge.app.ChallengeService|404|challenge_not_found", 3,
                    "community.challenge.ChallengeIT"),
            covered("community.challenge.app.ChallengeService|422|invalid_duration", 2,
                    "community.challenge.ChallengeIT"),
            covered("community.challenge.app.EntryShareFrameService|422|mosaic_not_ready", 1,
                    "community.challenge.EntryShareFrameIT"),
            covered("community.community.app.CommunityImageService|400|too_many_images", 1,
                    "community.community.CommunityImageIT"),
            covered("community.community.app.CommunityImageService|400|invalid_image", 1,
                    "community.community.CommunityImageIT"),
            covered("community.community.app.CommunityImageService|404|community_image_not_found", 1,
                    "community.community.CommunityImageIT"),
            covered("community.community.app.CommunityImageService|409|upload_intent_expired", 1,
                    "community.community.CommunityImageIT"),
            covered("community.community.app.CommunityImageService|409|upload_not_found", 1,
                    "community.community.CommunityImageIT"),
            covered("community.community.app.CommunityImageService|409|upload_size_mismatch", 1,
                    "community.community.CommunityImageIT"),
            covered("community.community.app.CommunityImageService|413|upload_too_large", 1,
                    "community.community.CommunityImageIT"),
            covered("community.community.app.CommunityImageService|415|unsupported_media_type", 2,
                    "community.community.CommunityImageIT"),
            covered("community.community.app.CommunityImageService|429|too_many_pending_images", 1,
                    "community.community.CommunityImageIT"),
            covered("integration.storage.UploadedPhoto|503|photo_check_busy", 1,
                    "integration.storage.UploadedPhotoTest"),
            covered("integration.storage.UploadedVideo|503|video_check_busy", 1,
                    "integration.storage.UploadedVideoTest"),
            covered("community.community.app.CommunityWrites|404|comment_not_found", 1,
                    "community.community.CommunityReplayIT"),
            covered("community.community.app.CommunityWrites|404|post_not_found", 1,
                    "community.community.CommunityReplayIT"),
            covered("community.community.app.CommunityWrites|422|request_fingerprint_mismatch", 1,
                    "community.community.CommunityReplayIT"),
            covered("community.community.app.CommunityService|400|cannot_block_self", 1,
                    "community.community.CommunityErrorContractIT"),
            covered("community.community.app.CommunityService|400|cannot_report_own", 1,
                    "community.community.CommunityErrorContractIT"),
            covered("community.community.app.FeedbackRequestService|403|not_author", 1,
                    "community.community.FeedbackRequestIT"),
            covered("community.community.app.FeedbackRequestService|404|post_not_found", 2,
                    "community.community.FeedbackRequestIT"),
            covered("community.community.app.PartnerRecruitmentService|400|invalid_recruitment", 1,
                    "community.community.PartnerRecruitmentIT"),
            covered("community.community.app.PartnerRecruitmentService|403|account_deactivated", 1,
                    "community.community.PartnerRecruitmentIT"),
            covered("community.community.app.PartnerRecruitmentService|403|not_author", 1,
                    "community.community.PartnerRecruitmentIT"),
            excluded("community.community.app.PartnerRecruitmentService|404|category_not_found", 1,
                    "모집 글은 고정 분류 free 에 쓴다. 그 분류 행이 없을 때만 나는 운영 설정 오류라 HTTP 로 재현하지 않는다"),
            covered("community.community.app.PartnerRecruitmentService|404|post_not_found", 1,
                    "community.community.PartnerRecruitmentIT"),
            covered("community.community.app.PartnerRecruitmentService|422|community_contact_info", 1,
                    "community.community.PartnerRecruitmentIT"),
            covered("community.community.app.CommunityService|400|invalid_cursor", 2,
                    "community.community.CommunityErrorContractIT"),
            covered("community.community.app.CommunityService|403|not_author", 1,
                    "community.community.CommunityErrorContractIT"),
            covered("community.community.app.CommunityService|404|category_not_found", 1,
                    "community.community.CommunityErrorContractIT"),
            covered("community.community.app.CommunityService|404|challenge_not_found", 1,
                    "community.community.CommunityLineDiscussionIT"),
            covered("community.community.app.CommunityService|404|comment_not_found", 1,
                    "community.community.CommunityErrorContractIT"),
            covered("community.community.app.CommunityService|404|post_not_found", 1,
                    "community.community.CommunityErrorContractIT"),
            covered("community.community.app.CommunityService|404|target_not_found", 1,
                    "community.community.CommunityErrorContractIT"),
            // 게시판 글·댓글 신고와 1:1 메시지 대화 신고(SOMA-1039).
            covered("community.community.app.CommunityService|409|already_reported", 2,
                    "community.community.CommunityErrorContractIT"),
            // 배우끼리 1:1 메시지(SOMA-1039).
            covered("community.message.app.MessageService|400|cannot_message_self", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.app.MessageService|404|post_not_found", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.app.MessageService|404|user_not_found", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.adapter.db.PostgresMessageRepository|400|invalid_cursor", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.adapter.db.PostgresMessageRepository|403|account_deactivated", 2,
                    "community.message.MessageEndpointIT"),
            covered("community.message.adapter.db.PostgresMessageRepository|403|message_blocked", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.adapter.db.PostgresMessageRepository|403|partner_unavailable", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.adapter.db.PostgresMessageRepository|404|conversation_not_found", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.adapter.db.PostgresMessageRepository|404|message_not_found", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.adapter.db.PostgresMessageRepository|404|user_not_found", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.adapter.db.PostgresMessageRepository|422|request_fingerprint_mismatch", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.adapter.db.PostgresMessageRepository|429|daily_conversation_limit", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.message.adapter.db.PostgresMessageRepository|429|daily_message_limit", 1,
                    "community.message.MessageEndpointIT"),
            covered("community.community.app.CommunityService|422|community_contact_info", 1,
                    "community.community.CommunityErrorContractIT"),
            covered("coaching.coach.app.ConversationService|502|coach_response_unavailable", 1,
                    "coaching.coach.adapter.web.CoachReadsProfileIT"),
            covered("coaching.coach.app.ConversationService|409|request is still processing", 1,
                    "platform.observability.HttpMonitoringIT"),
            // 자유 입력칸 공용 글자 범위(SOMA-922). 댓글·신고·이름·대본 등이 같은 한 곳에서 거절한다.
            covered("platform.text.InputCharset|400|unreadable_text", 2,
                    "platform.text.InputCharsetTest"),
            covered("coaching.coach.app.ConversationService|400|unreadable_text", 1,
                    "coaching.coach.app.ConversationServiceTest"),
            covered("content.admin.app.AdminService|404|challenge_video_not_found", 1,
                    "content.admin.AdminEndpointIT"),
            covered("content.admin.app.AdminService|404|reading_session_not_found", 1,
                    "content.admin.AdminEndpointIT"),
            covered("content.admin.app.AdminService|404|reading_recording_not_found", 1,
                    "content.admin.AdminEndpointIT"),
            covered("content.admin.app.AdminService|404|upload_video_not_found", 1,
                    "content.admin.AdminEndpointIT"),
            covered("content.admin.app.AdminService|503|playback_unavailable", 1,
                    "content.admin.AdminEndpointIT"),
            covered("content.poster.app.PosterService|404|poster_not_found", 1,
                    "content.poster.PosterEndpointIT"),
            covered("content.poster.app.PosterService|413|upload_too_large", 1,
                    "content.poster.PosterEndpointIT"),
            covered("content.poster.app.PosterService|415|unsupported_media_type", 1,
                    "content.poster.PosterEndpointIT"),
            covered("content.poster.app.PosterService|422|duplicate_poster", 1,
                    "content.poster.PosterEndpointIT"),
            covered("content.blog.adapter.web.BlogController|429|rate limit exceeded", 1,
                    "content.blog.BlogEndpointIT"),
            covered("content.blog.app.BlogService|404|post_not_found", 2,
                    "content.blog.BlogEndpointIT"),
            covered("content.blog.app.BlogService|404|image_not_found", 1,
                    "content.blog.BlogEndpointIT"),
            covered("content.blog.app.BlogService|409|slug_taken", 2,
                    "content.blog.BlogEndpointIT"),
            covered("content.blog.app.BlogService|413|upload_too_large", 1,
                    "content.blog.BlogEndpointIT"),
            covered("content.blog.app.BlogService|415|unsupported_media_type", 1,
                    "content.blog.BlogEndpointIT"),
            covered("account.auth.app.AppleTransferService|503|provider_not_configured", 1,
                    "account.auth.AppleTransferIT"),
            covered("content.ads.app.AdAdminService|404|ad_not_found", 1,
                    "content.ads.AdAdminEndpointIT"),
            covered("content.ads.app.AdAdminService|413|upload_too_large", 1,
                    "content.ads.AdAdminEndpointIT"),
            covered("content.ads.app.AdAdminService|415|unsupported_media_type", 1,
                    "content.ads.AdAdminEndpointIT"),
            covered("content.admissions.app.AdmissionsService|404|university_not_found", 1,
                    "content.admissions.AdmissionsEndpointIT"),

            // 로그인·가입 제출·갱신이 함께 쓰는 IP·주체 한도 둘, 그리고 게스트 만들기의 시간당 한도.
            covered("account.auth.adapter.web.AuthController|429|rate limit exceeded", 3,
                    "platform.security.RateLimitContractIT"),
            covered("account.auth.app.AuthService|400|unsupported_provider", 1,
                    "platform.web.AuthErrorContractIT"),
            covered("account.auth.app.AuthService|401|invalid_provider_token", 1,
                    "platform.web.AuthErrorContractIT"),
            covered("account.auth.app.SessionTokens|401|invalid_refresh_token", 1,
                    "platform.web.AuthErrorContractIT"),
            covered("account.auth.app.AuthService|401|invalid_signup_token", 1,
                    "account.auth.AccountLoginIT"),
            covered("account.auth.app.AuthService|422|authorization_code_required", 1,
                    "account.auth.AccountLoginIT"),
            covered("account.auth.app.AuthService|409|account_exists_with_different_provider", 1,
                    "account.auth.AccountStatusContractIT"),
            covered("account.auth.app.AuthService|503|provider_not_configured", 1,
                    "platform.web.AuthErrorContractIT"),
            covered("account.auth.adapter.db.PostgresAuthRepository|403|account_deactivated", 1,
                    "account.auth.AuthStoreIT"),
            covered("account.auth.app.SessionTokens|401|guest_transferred", 1,
                    "account.transfer.GuestTransferIT"),
            covered("account.auth.app.AuthService|502|provider_unavailable", 1,
                    "account.auth.AccountProvidersIT"),
            covered("account.auth.adapter.web.ProviderDisconnectController|401|invalid_provider_signature", 1,
                    "account.auth.ProviderDisconnectCallbackIT"),
            covered("account.auth.adapter.web.ProviderDisconnectController|413|upload_too_large", 1,
                    "account.auth.ProviderDisconnectCallbackIT"),
            covered("account.auth.adapter.web.ProviderDisconnectController|503|provider_not_configured", 1,
                    "account.auth.AccountDisabledProvidersIT"),


            covered("account.consent.app.ConsentService|404|consent_document_not_found", 2,
                    "account.consent.ConsentEndpointIT"),
            covered("account.consent.app.ConsentService|409|consent_document_outdated", 1,
                    "account.consent.ConsentEndpointIT"),
            covered("account.consent.app.ConsentService|422|consent_decisions_incomplete", 1,
                    "account.auth.AccountLoginIT"),
            covered("account.consent.app.ConsentService|403|member_only", 1,
                    "account.auth.AccountGuestIT"),
            covered("account.consent.app.ConsentService|422|age_confirmation_required", 1,
                    "account.auth.AccountGuestIT"),
            covered("account.consent.app.ConsentService|422|required_consent_cannot_be_declined", 1,
                    "account.consent.ConsentEndpointIT"),


            covered("account.profile.app.ProfileService|403|account_deactivated", 1,
                    "account.profile.AccountWritesAndPhotoCleanupIT"),
            excluded("account.profile.app.ProfileService|404|user_not_found", 1,
                    "인증 의존성이 이미 유저를 읽은 뒤라, 같은 요청 안에서 유저가 사라져야 도달한다. "
                            + "API 만으로는 만들 수 없다. 하네스도 같은 사유로 제외했다."),
            covered("account.profile.app.ProfileService|409|upload_intent_expired", 1,
                    "account.profile.AccountProfileIT"),
            covered("account.profile.app.ProfileService|409|upload_not_found", 1,
                    "account.profile.AccountProfileIT"),
            covered("account.profile.app.ProfileService|409|upload_size_mismatch", 1,
                    "account.profile.AccountProfileIT"),
            covered("account.profile.app.ProfileService|413|upload_too_large", 1,
                    "account.profile.AccountProfileIT"),
            covered("account.profile.app.ProfileService|415|unsupported_media_type", 2,
                    "account.profile.AccountProfileIT"),
            covered("account.profile.app.ProfileService|422|not_under_14", 1,
                    "account.profile.AccountProfileIT"),
            covered("account.profile.app.ProfileService|422|under_14", 1,
                    "account.profile.AccountProfileIT"),
            covered("account.profile.app.ProfileService|422|under_14_account_closed", 1,
                    "account.profile.AccountProfileIT"),




            covered("account.portfolio.adapter.web.PublicPortfolioController|429|rate limit exceeded", 1,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|403|account_deactivated", 1,
                    "account.profile.AccountWritesAndPhotoCleanupIT"),
            covered("account.portfolio.app.PortfolioService|404|portfolio_credit_not_found", 1,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|404|portfolio_not_found", 2,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|404|portfolio_photo_not_found", 1,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|409|upload_intent_expired", 1,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|409|upload_not_found", 1,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|409|upload_size_mismatch", 1,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|413|upload_too_large", 1,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|415|unsupported_media_type", 2,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|422|order_mismatch", 2,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|422|portfolio_credit_limit_exceeded", 1,
                    "account.portfolio.AccountPortfolioIT"),
            covered("account.portfolio.app.PortfolioService|422|portfolio_photo_limit_exceeded", 1,
                    "account.portfolio.AccountPortfolioIT"),
            // 대본 리딩(reading.script). 규칙에 걸린 422 는 사유 코드 하나다.
            covered("reading.reading.app.script.ScriptCocreateService|403|account_deactivated", 1,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptService|403|account_deactivated", 1,
                    "reading.reading.ReadingScriptIT"),
            covered("reading.reading.app.script.ScriptService|404|script_not_found", 1,
                    "reading.reading.ReadingScriptIT"),
            covered("reading.reading.app.script.ScriptService|404|line_not_found", 1,
                    "reading.reading.ReadingScriptIT"),
            covered("reading.reading.app.script.ScriptService|422|invalid_characters", 1,
                    "reading.reading.ReadingScriptIT"),
            covered("reading.reading.app.script.ScriptService|422|empty_range", 1,
                    "reading.reading.ReadingScriptIT"),
            covered("reading.reading.app.script.ScriptService|422|invalid_line", 1,
                    "reading.reading.ReadingScriptIT"),
            covered("reading.reading.app.script.ScriptService|422|no_characters", 1,
                    "reading.reading.ReadingScriptIT"),
            covered("reading.reading.app.script.ScriptService|422|request_fingerprint_mismatch", 1,
                    "reading.reading.ReadingScriptIT"),
            covered("reading.reading.app.script.ScriptService|422|script_limit", 1,
                    "reading.reading.ReadingScriptIT"),
            covered("reading.reading.app.script.ScriptService|422|script_too_long", 1,
                    "reading.reading.ReadingScriptIT"),
            // 대본 나누기 요청(reading.script 「나누기 작업」).
            covered("reading.reading.app.script.ScriptImportService|403|account_deactivated", 1,
                    "reading.reading.ReadingImportIT"),
            covered("reading.reading.app.script.ScriptImportService|403|script_split_consent_required", 1,
                    "reading.reading.ReadingImportIT"),
            covered("reading.reading.app.script.ScriptImportService|404|import_not_found", 1,
                    "reading.reading.ReadingImportIT"),
            covered("reading.reading.app.script.ScriptImportService|422|request_fingerprint_mismatch", 1,
                    "reading.reading.ReadingImportIT"),
            covered("reading.reading.app.script.ScriptImportService|422|script_limit", 1,
                    "reading.reading.ReadingImportIT"),
            covered("reading.reading.app.script.ScriptImportService|422|script_too_long", 1,
                    "reading.reading.ReadingImportIT"),
            covered("reading.reading.app.script.ScriptImportService|429|script_split_daily_limit", 1,
                    "reading.reading.ReadingImportIT"),
            covered("reading.reading.app.script.ScriptImportService|429|script_upload_busy", 1,
                    "reading.reading.app.script.ScriptImportServiceTest"),
            // 대본 원본 파일(reading.script 「원본 파일」). not_ready 는 읽기(덜 올라옴)와 나누기(안 읽음) 두 자리다.
            covered("reading.reading.app.script.ScriptUploadService|403|account_deactivated", 1,
                    "reading.reading.app.script.ScriptUploadServiceTest"),
            covered("reading.reading.app.script.ScriptUploadService|403|script_split_consent_required", 1,
                    "reading.reading.ReadingUploadIT"),
            covered("reading.reading.app.script.ScriptUploadService|404|script_upload_not_found", 1,
                    "reading.reading.ReadingUploadIT"),
            covered("reading.reading.app.script.ScriptUploadService|422|script_file_too_large", 1,
                    "reading.reading.ReadingUploadIT"),
            covered("reading.reading.app.script.ScriptUploadService|422|script_file_unreadable", 3,
                    "reading.reading.ReadingUploadIT"),
            covered("reading.reading.app.script.ScriptUploadService|422|script_too_long", 2,
                    "reading.reading.ReadingUploadIT"),
            covered("reading.reading.app.script.ScriptUploadService|422|script_upload_not_ready", 2,
                    "reading.reading.ReadingUploadIT"),
            covered("reading.reading.app.script.ScriptUploadService|422|script_upload_used", 1,
                    "reading.reading.ReadingUploadIT"),
            covered("reading.reading.app.script.ScriptUploadService|429|script_split_daily_limit", 1,
                    "reading.reading.app.script.ScriptUploadServiceTest"),
            // 읽기 자리를 못 얻음. 인터럽트로 기다림이 끊긴 것도 같은 응답이다.
            covered("reading.reading.app.script.ScriptUploadService|429|script_upload_busy", 1,
                    "reading.reading.app.script.ScriptUploadServiceTest"),
            // 리딩 회차(reading.cast · reading.session). script_not_found 는 시작과 목록 두 자리다.
            covered("reading.reading.app.SessionService|404|script_not_found", 2,
                    "reading.reading.ReadingSessionIT"),
            covered("reading.reading.app.SessionService|404|session_not_found", 1,
                    "reading.reading.ReadingSessionIT"),
            covered("reading.reading.app.SessionService|409|session_closed", 1,
                    "reading.reading.ReadingSessionIT"),
            covered("reading.reading.app.SessionService|422|empty_range", 1,
                    "reading.reading.ReadingSessionIT"),
            covered("reading.reading.app.SessionService|422|invalid_characters", 1,
                    "reading.reading.ReadingSessionIT"),
            covered("reading.reading.app.SessionService|422|invalid_line", 1,
                    "reading.reading.ReadingSessionIT"),
            covered("reading.reading.app.SessionService|422|request_fingerprint_mismatch", 1,
                    "reading.reading.ReadingSessionIT"),
            covered("reading.reading.app.SessionService|422|session_limit", 1,
                    "reading.reading.ReadingSessionIT"),
            // 리딩 발음 보고서(SOMA-606, 실험·허용 사용자만). 404 는 꺼짐·허용 밖과 내 회차가 아님 둘이다.
            covered("reading.reading.app.PronunciationReportService|404|pronunciation_not_available", 1,
                    "reading.reading.app.PronunciationReportServiceTest"),
            covered("reading.reading.app.PronunciationReportService|404|session_not_found", 1,
                    "reading.reading.app.PronunciationReportServiceTest"),
            // 리딩 회차 평가(reading.session, SOMA-661). 노트 평가와 같은 모양이고 404 는 회차 조회와 같다.
            covered("reading.reading.app.SessionRatingService|404|session_not_found", 1,
                    "reading.reading.ReadingSessionRatingIT"),
            covered("reading.reading.app.SessionRatingService|422|comment_too_long", 1,
                    "reading.reading.ReadingSessionRatingIT"),
            covered("reading.reading.app.SessionRatingService|422|request_fingerprint_mismatch", 1,
                    "reading.reading.ReadingSessionRatingIT"),
            excluded("reading.reading.app.SessionRatingService|403|account_deactivated", 1,
                    "노트 평가와 같은 자리다 — 게이트가 먼저 같은 403 을 내고, 평가에는 바깥 호출이 없다."),
            // 암기 표시(reading.memorization).
            covered("reading.reading.app.MemorizationService|404|line_not_found", 1,
                    "reading.reading.ReadingMemorizationIT"),
            covered("reading.reading.app.MemorizationService|404|script_not_found", 1,
                    "reading.reading.ReadingMemorizationIT"),
            covered("reading.reading.app.MemorizationService|422|invalid_line", 1,
                    "reading.reading.ReadingMemorizationIT"),
            // 리딩 녹음(reading.recording). 변환 실패는 5xx 팩토리(unexpected)로 만든다.
            covered("reading.reading.app.RecordingService|404|recording_not_found", 1,
                    "reading.reading.ReadingRecordingIT"),
            covered("reading.reading.app.RecordingService|404|session_not_found", 1,
                    "reading.reading.ReadingRecordingIT"),
            covered("reading.reading.app.RecordingService|422|invalid_line", 1,
                    "reading.reading.ReadingRecordingIT"),
            covered("reading.reading.app.RecordingService|422|recording_empty", 1,
                    "reading.reading.ReadingRecordingIT"),
            covered("reading.reading.app.RecordingService|422|recording_quota", 1,
                    "reading.reading.ReadingRecordingIT"),
            covered("reading.reading.app.RecordingService|422|recording_too_long", 1,
                    "reading.reading.ReadingRecordingIT"),
            covered("reading.reading.app.RecordingService|503|audio_conversion_failed", 1,
                    "reading.reading.ReadingRecordingIT"),
            // 예시 대본 고르기(reading.script 「예시 대본」, V61). 없는 id 와 꺼진 id 가 같은 404 다.
            covered("reading.reading.app.script.ReadingExampleService|404|reading_example_not_found", 1,
                    "reading.reading.ReadingExampleIT"),
            covered("reading.reading.app.script.ReadingExampleService|404|reading_example_audio_not_found", 1,
                    "reading.reading.ReadingExampleIT"),
            // 찍을 대사 같이 만들기(reading.cocreate, SOMA-721). 모델 실패와 검사 불통과는 같은 502 다.
            // 늦게 끝난 요청 — 그사이 같은 요청이 다시 와 줄이 지워졌거나 다른 수정이 표시를 새로 켜 저장소의 조건부 UPDATE 가 0행일 때다.
            covered("reading.reading.adapter.db.PostgresScriptCocreateRepository|409|sample_script_in_progress", 1,
                    "reading.reading.ScriptCocreateRepositoryIT"),
            covered("reading.reading.adapter.db.PostgresScriptCocreateRepository|409|sample_script_version_conflict", 1,
                    "reading.reading.ScriptCocreateRepositoryIT"),
            covered("reading.reading.app.script.ScriptCocreateService|404|sample_script_not_found", 2,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|409|sample_script_busy", 3,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|409|sample_script_in_progress", 2,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|409|sample_script_saved", 2,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|409|sample_script_version_conflict", 1,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|422|sample_script_invalid_options", 2,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|422|sample_script_no_change", 1,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|422|sample_script_version_not_found", 1,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|429|free_sample_script_daily_limit", 1,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            // 만든 수를 다 썼을 때와, 실패한 수를 다 쓴 만들기·고치기다.
            covered("reading.reading.app.script.ScriptCocreateService|429|sample_script_daily_limit", 3,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|429|sample_script_revision_limit", 1,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|502|sample_script_failed", 2,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            covered("reading.reading.app.script.ScriptCocreateService|502|sample_script_revision_failed", 2,
                    "reading.reading.app.script.ScriptCocreateServiceTest"),
            // 리딩 녹음 코치(reading.recording-coach, 실험). 모델 실패와 빈 답은 같은 503 이다.
            covered("reading.reading.adapter.web.ReadingVoiceController|404|session_not_found", 1,
                    "reading.reading.ReadingVoiceCoachingIT"),
            // 고품질 목소리. 이 회차에서 못 쓰는 것과 이 줄만 못 만든 것은 503 코드가 다르다.
            covered("reading.reading.app.CloudVoiceService|400|invalid_voice_request", 1,
                    "reading.reading.app.CloudVoiceServiceTest"),
            covered("reading.reading.app.CloudVoiceService|403|cloud_voice_consent_required", 1,
                    "reading.reading.app.CloudVoiceServiceTest"),
            covered("reading.reading.app.CloudVoiceService|409|cloud_voice_too_far_ahead", 1,
                    "reading.reading.app.CloudVoiceServiceTest"),
            covered("reading.reading.app.CloudVoiceService|429|cloud_voice_daily_limit", 1,
                    "reading.reading.app.CloudVoiceServiceTest"),
            covered("reading.reading.app.CloudVoiceService|429|cloud_voice_monthly_limit", 2,
                    "reading.reading.app.CloudVoiceServiceTest"),
            covered("reading.reading.app.CloudVoiceService|503|cloud_voice_temporarily_unavailable", 1,
                    "reading.reading.app.CloudVoiceServiceTest"),
            covered("reading.reading.app.CloudVoiceService|503|cloud_voice_unavailable", 1,
                    "reading.reading.app.CloudVoiceServiceTest"),
            covered("reading.reading.adapter.web.VoiceController|403|member_only", 1,
                    "reading.reading.CloudVoiceIT"),
            covered("reading.reading.adapter.web.VoiceSampleController|404|voice_sample_not_found", 1,
                    "reading.reading.VoiceSampleIT"),
            // 리딩 기기 목소리 모델(fp16 묶음) 주소. 위치 설정·스토리지가 없으면 503 이고 앱은 원본 fp32 를 받는다.
            covered("reading.reading.app.VoiceModelService|503|voice_model_unavailable", 1,
                    "reading.reading.app.VoiceModelServiceTest"),
            // 0.1.0 코치 대화·노트(practice.coach, practice.note). 저장만 새 표로 옮겼고 행동 규칙은 그대로다.
            covered("coaching.coach.app.ConversationService|404|conversation_not_found", 1,
                    "coaching.coach.CoachConversationIT"),
            covered("coaching.coach.app.ConversationService|404|note_not_found", 1,
                    "coaching.coach.CoachConversationIT"),
            covered("coaching.coach.app.ConversationService|404|practice_not_found", 1,
                    "coaching.coach.CoachConversationIT"),
            covered("coaching.coach.app.ConversationService|409|analysis_not_ready", 1,
                    "coaching.coach.CoachConversationIT"),
            covered("coaching.coach.app.ConversationService|409|conversation_closed", 2,
                    "coaching.coach.CoachConversationIT"),
            covered("coaching.coach.app.ConversationService|409|conversation_conflict", 4,
                    "coaching.coach.CoachConversationIT"),
            // 대화 이어하기(SOMA-782): 응답 상한 가까움·이어 갈 수 없는 대화.
            covered("coaching.coach.app.ConversationService|409|conversation_limit_reached", 1,
                    "coaching.coach.app.ConversationServiceTest"),
            covered("coaching.coach.app.ConversationService|409|conversation_not_resumable", 1,
                    "coaching.coach.app.ConversationServiceTest"),
            // 다시 열 회차의 묶음에 닫히지 않은 다른 회차가 있다(묶음당 하나, practice.resume).
            covered("coaching.coach.app.ConversationService|409|practice_in_progress", 1,
                    "coaching.coach.CoachConversationIT"),
            covered("coaching.coach.app.ConversationService|422|request_fingerprint_mismatch", 1,
                    "coaching.coach.CoachConversationIT"),
            // 바깥 호출이 도는 사이에 탈퇴가 끝났다 — 저장 직전의 계정 상태 확인이 낸다(practice.coach).
            covered("coaching.coach.app.ConversationService|403|account_deactivated", 1,
                    "coaching.coach.CoachConversationIT"),
            // 배우 일지(practice.journal, SOMA-720). 없는 회차·남의 회차는 한 404 이고, 일지가 없거나 남의 것이면 journal_not_found 다.
            covered("coaching.coach.app.JournalService|404|practice_not_found", 1,
                    "coaching.coach.app.JournalServiceTest"),
            covered("coaching.coach.app.JournalService|404|journal_not_found", 2,
                    "coaching.coach.app.JournalServiceTest"),
            // 노트 평가(practice.note). 게이트·소유권은 노트 조회와 같아 없는 것·남의 것·노트 없음이 한 404 다.
            covered("coaching.coach.app.NoteRatingService|404|note_not_found", 1,
                    "coaching.coach.NoteRatingIT"),
            covered("coaching.coach.app.NoteRatingService|422|comment_too_long", 1,
                    "coaching.coach.NoteRatingIT"),
            covered("coaching.coach.app.NoteRatingService|422|request_fingerprint_mismatch", 1,
                    "coaching.coach.NoteRatingIT"),
            excluded("coaching.coach.app.NoteRatingService|403|account_deactivated", 1,
                    "배우 기억과 같은 자리다 — 게이트가 먼저 같은 403 을 내고, 평가에는 바깥 호출이 없다."),
            // 배우 기억 네 칸(practice.memory). 바깥 호출이 없어 게이트와 저장 사이의 창이 좁다.
            excluded("coaching.memory.app.ActorMemoryService|403|account_deactivated", 1,
                    "게이트가 먼저 같은 403 을 낸다. 여기까지 오려면 게이트를 지난 뒤 다른 기기의 탈퇴가 "
                            + "커밋돼야 하고, 그 사이에는 바깥 호출도 없어 API 만으로는 만들 수 없다."),
            // 연습 회차·묶음(practice.start, practice.resume, practice.analyze). 409 는 코드만이고 진행 중 회차 id 는
            // 묶음 조회에서 얻는다.
            covered("coaching.practice.app.PracticeService|404|session_not_found", 1,
                    "reading.reading.ReadingVoiceCoachingIT"),
            covered("coaching.practice.app.PracticeService|422|reading_voice_not_enough_audio", 1,
                    "reading.reading.ReadingVoiceCoachingIT"),
            covered("coaching.practice.app.PracticeService|403|member_only", 1,
                    "coaching.practice.PracticeLifecycleIT"),
            covered("coaching.practice.app.PracticeService|404|practice_not_found", 1,
                    "coaching.practice.PracticeLifecycleIT"),
            covered("coaching.practice.app.PracticeService|409|analysis_already_finished", 1,
                    "coaching.practice.PracticeLifecycleIT"),
            covered("coaching.practice.app.PracticeService|409|analysis_not_failed", 1,
                    "coaching.practice.PracticeLifecycleIT"),
            covered("coaching.practice.app.PracticeService|404|analysis_not_found", 1,
                    "coaching.coach.adapter.web.CoachReadsProfileIT"),
            covered("coaching.practice.app.PracticeService|409|practice_in_progress", 1,
                    "coaching.practice.PracticeLifecycleIT"),
            covered("coaching.practice.app.PracticeService|422|request_fingerprint_mismatch", 1,
                    "coaching.practice.PracticeLifecycleIT"),
            covered("coaching.practice.app.PracticeService|422|video_not_ready", 1,
                    "coaching.practice.PracticeLifecycleIT"),
            covered("coaching.practice.app.PracticeService|429|guest_daily_analysis_limit", 1,
                    "coaching.practice.PracticeLifecycleIT"),
            // 영상 보관함(practice.record, practice.library). 사용처는 조회 응답에서 보고 오류 본문은 코드 하나다.
            covered("library.video.app.VideoService|404|upload_intent_not_found", 2,
                    "library.video.VideoLibraryIT"),
            covered("library.video.app.VideoService|404|video_not_found", 1,
                    "library.video.VideoLibraryIT"),
            covered("library.video.app.VideoService|422|request_fingerprint_mismatch", 1,
                    "library.video.VideoLibraryIT"),
            covered("library.video.app.VideoService|422|upload_expired", 2,
                    "library.video.VideoLibraryIT"),
            covered("library.video.app.VideoService|422|video_in_use", 1,
                    "library.video.VideoLibraryIT"),
            covered("library.video.app.VideoService|409|video_in_public_entry", 1,
                    "library.video.VideoLibraryIT"),
            covered("library.video.app.VideoService|422|video_not_ready", 3,
                    "library.video.VideoLibraryIT"),
            covered("library.video.app.VideoService|422|video_quota", 2,
                    "library.video.VideoLibraryIT"),
            covered("library.video.app.VideoService|422|video_too_large", 1,
                    "library.video.VideoLibraryIT"),
            covered("library.video.app.VideoService|422|video_too_long", 1,
                    "library.video.VideoLibraryIT"),
            covered("notification.push.adapter.web.PushController|429|rate limit exceeded", 1,
                    "notification.push.AccountNotificationIT"),
            // 푸시 탭 기록(push.open, SOMA-926). 게스트는 푸시 토큰이 없어 회원 전용이다.
            covered("notification.push.adapter.web.PushOpenController|403|member_only", 1,
                    "account.auth.AccountGuestIT"),
            covered("notification.push.adapter.web.PushOpenController|429|rate limit exceeded", 1,
                    "notification.push.PushOpenIT"),
            covered("content.support.app.SupportInquiryService|404|support_inquiry_not_found", 1,
                    "content.support.SupportInquiryIT"),
            covered("content.support.adapter.web.SupportInquiryController|429|rate limit exceeded", 1,
                    "content.support.SupportInquiryIT"),
            // 앱 광고 칸(app.ads, SOMA-876). 상세와 노출·클릭 기록이 없는 광고에 같은 404 를 낸다.
            covered("content.ads.adapter.web.AdController|404|ad_not_found", 1,
                    "content.ads.AdEndpointIT"),
            covered("account.transfer.adapter.web.GuestTransferController|404|transfer_code_not_found", 1,
                    "account.transfer.GuestTransferIT"),
            covered("account.transfer.adapter.web.GuestTransferController|429|rate limit exceeded", 1,
                    "account.transfer.GuestTransferIT"),
            covered("account.transfer.app.GuestTransferService|409|memory_choice_required", 1,
                    "account.transfer.GuestTransferIT"),

            covered("platform.security.AccessGate|403|guest_only", 1,
                    "account.auth.AccountGuestIT"),
            covered("platform.security.AccessGate|403|member_only", 2,
                    "account.auth.AccountGuestIT"),
            covered("platform.security.CurrentUserService|403|guest_transferred", 1,
                    "account.transfer.GuestTransferIT"),
            // 회원의 전체 동의, 게스트의 기능별 동의, 웹 유입의 개인정보 동의는 별도 경계다.
            // 게스트 기능은 AccountGuestIT, 웹 유입은 SignupAttributionIT가 검증한다.
            covered("platform.security.AccessGate|403|consent_required", 2,
                    "account.consent.ConsentEndpointIT"),
            covered("platform.security.AccessGate|403|profile_required", 1,
                    "account.profile.AccountProfileIT"),
            covered("platform.security.AccessGate|429|rate limit exceeded", 1,
                    "platform.security.RateLimitContractIT"),
            // 운영 경로 전부(/v2/admin)의 토큰 검사다.
            covered("platform.security.OperatorGate|401|Unauthorized", 1,
                    "content.admin.AdminEndpointIT"),
            covered("platform.security.OperatorGate|429|rate limit exceeded", 1,
                    "platform.security.OperatorGateTest"),
            covered("platform.security.AuthenticatedUser|403|account_deactivated", 1,
                    "account.auth.AccountStatusContractIT"),
            covered("platform.security.CurrentUserService|401|invalid or missing access token", 3,
                    "platform.web.AuthErrorContractIT"),

            covered("platform.web.RequestBodyCachingFilter|413|upload_too_large", 1,
                    "platform.web.ValidationErrorContractIT"),
            covered("platform.web.RequestBodyValidationInterceptor|413|upload_too_large", 1,
                    "platform.web.ValidationErrorContractIT"),

            // advice 가 예외를 거치지 않고 직접 만드는 여섯 자리. 동적 상태 둘은 Spring
            // ErrorResponse의 4xx와 5xx 갈래이며, 각각 reason phrase와 내부 오류 detail을 낸다.
            // 500 은 그 밖의 미처리 예외, 503 은 스토리지 자격증명이 없을 때의 계약이다.
            // 404·405 는 Spring 표준 예외를 FastAPI 표기로 옮긴 것이다.
            covered(ADVICE + "|404|Not Found", 1, "platform.web.AuthErrorContractIT"),
            covered(ADVICE + "|405|Method Not Allowed", 1, "platform.web.AuthErrorContractIT"),
            // multipart 가 컨테이너 상한을 넘었다 — 핸들러 전이라 안전망 코드다(리딩 녹음, 실제 서버로 본다).
            covered(ADVICE + "|413|upload_too_large", 1, "reading.reading.ReadingRecordingUploadServerIT"),
            // 앱이 multipart 를 보내다 끊었다 — 받을 사람이 없는 응답이고 보고하지 않는다.
            covered(ADVICE + "|400|Bad Request", 1, "platform.web.ApiErrorAdviceTest"),
            covered(ADVICE + "|500|internal_server_error", 1,
                    "platform.web.ApiErrorAdviceTest"),
            covered(ADVICE + "|503|storage_not_configured", 1,
                    "coaching.report.adapter.web.ReportNoStorageIT"),
            covered(ADVICE + "|" + DYNAMIC_STATUS + "|" + DYNAMIC, 1,
                    "platform.web.ApiErrorAdviceTest"),
            covered(ADVICE + "|" + DYNAMIC_STATUS + "|internal_server_error", 1,
                    "platform.web.ApiErrorAdviceTest"));

    @Test
    void everySiteInTheSourceIsInTheTable() {
        Map<String, Integer> actual = scanSourceTree();

        List<String> unlisted = actual.keySet().stream()
                .filter(site -> !EXPECTED.containsKey(site))
                .sorted()
                .toList();
        assertThat(unlisted)
                .as("표에 없는 오류 지점이다. 이 응답을 단언하는 테스트를 만들고 표에 적어라")
                .isEmpty();

        List<String> miscounted = actual.entrySet().stream()
                .filter(found -> EXPECTED.get(found.getKey()).occurrences()
                        != found.getValue())
                .map(found -> "%s: 표 %d 회 · 실제 %d 회".formatted(
                        found.getKey(),
                        EXPECTED.get(found.getKey()).occurrences(),
                        found.getValue()))
                .sorted()
                .toList();
        assertThat(miscounted)
                .as("한 연산이 던지던 것을 둘이 던지면 뜻이 갈린다. 늘어난 자리를 확인하고 표를 고쳐라")
                .isEmpty();
    }

    @Test
    void everyRowStillExistsInTheSource() {
        Map<String, Integer> actual = scanSourceTree();

        assertThat(EXPECTED.keySet().stream().filter(site -> !actual.containsKey(site)).sorted())
                .as("소스에서 사라진 지점이 표에 남아 있다. 그 계약이 정말 없어진 것인지 보고 지워라")
                .isEmpty();
    }

    @Test
    void everyNamedTestClassExists() throws Exception {
        for (Map.Entry<String, Coverage> row : EXPECTED.entrySet()) {
            String testClass = row.getValue().testClass();
            if (testClass == null) {
                assertThat(row.getValue().exclusion())
                        .as("%s 는 커버도 제외 사유도 없다", row.getKey())
                        .isNotBlank();
                continue;
            }
            assertThat(Class.forName(PACKAGE_PREFIX + testClass))
                    .as("%s 가 가리키는 테스트", row.getKey())
                    .isNotNull();
        }
    }

    /**
     * 검사기 자신을 반증한다.
     *
     * <p><b>통과할 수 있는 검사는 통과하지 못하는 경우도 보여야 판정으로 쓸 수 있다.</b> 스캐너가
     * 아무것도 못 찾는 상태여도 위의 셋은 전부 초록이므로(표에 없는 것 0 · 사라진 것은 잡히지만
     * 그건 다른 실패다), 여기서 <b>실제로 일어날 형태의 소스</b>를 주어 무엇을 잡고 무엇을 흘리는지
     * 못박는다.
     */
    @Test
    void theScannerReadsTheFormsThatActuallyOccur() {
        String source = """
                class Sample {
                    // 주석 안의 new ApiException(999, "주석") 은 세지 않는다
                    /* 블록 주석의 new ApiException(998, "블록") 도 마찬가지 */
                    void one() {
                        throw new ApiException(404, "post_not_found");
                    }
                    void two() {
                        throw new ApiException(
                                409,
                                "request is still processing",
                                Map.of("X-Request-Id", requestId.toString()));
                    }
                    void three() { throw new ApiException(502, exception.getMessage()); }
                    void four() { throw new ApiException(400, "괄호 ) 와 쉼표 , 가 든 문구"); }
                    void five() { throw ApiException.external(502, exception.getMessage(), exception); }
                    void six() { throw ApiException.unexpected(503, "provider_not_configured", exception); }
                    String seven = \"""
                            텍스트 블록 안의 new ApiException(997, "블록문자열")
                            \""";
                    Object eight(int status, String detail) { return body(status, detail); }
                    Object nine(ErrorResponse error) {
                        return body(error.getStatusCode().value(), "internal_server_error");
                    }
                }
                """;

        assertThat(scan(source)).containsExactlyInAnyOrder(
                "404|post_not_found",
                "409|request is still processing",
                "502|" + DYNAMIC,
                "502|" + DYNAMIC,
                "503|provider_not_configured",
                "400|괄호 ) 와 쉼표 , 가 든 문구");
        assertThat(scan(source, "return body")).containsExactlyInAnyOrder(
                DYNAMIC_STATUS + "|" + DYNAMIC,
                DYNAMIC_STATUS + "|internal_server_error");
    }

    /** 소스 전체를 훑어 {@code 소유 클래스|상태|detail} → 횟수를 만든다. */
    private static Map<String, Integer> scanSourceTree() {
        Map<String, Integer> found = new LinkedHashMap<>();
        MainSources.javaFiles().forEach((relative, path) -> {
            String owner = relative
                    .replace(".java", "")
                    .replace(java.io.File.separatorChar, '.')
                    .replace(PACKAGE_PREFIX, "");
            String text = read(path);
            if (!API_EXCEPTION.equals(owner)) {
                for (String site : scan(text)) {
                    found.merge(owner + "|" + site, 1, Integer::sum);
                }
            }
            // advice 는 예외를 거치지 않고 응답을 직접 만든다. 마커를 파일 하나로 한정하는
            // 이유는 `body(` 가 흔한 이름이라 다른 곳에서 오탐이 되기 때문이다.
            if (ADVICE.equals(owner)) {
                for (String site : scan(text, "return body")) {
                    found.merge(owner + "|" + site, 1, Integer::sum);
                }
            }
        });
        return found;
    }

    /**
     * 한 파일에서 {@code 상태|detail} 목록을 뽑는다. 상태나 detail 이 리터럴이 아니어도 지점을
     * 빼지 않고 동적 행으로 센다.
     *
     * <p>소스 스캐너는 {@code error.getStatusCode().value()}가 런타임에 낼 모든 값을 알 수 없다.
     * 그렇다고 검사에서 빼면 catch-all의 계약이 다시 검사 밖으로 빠지므로, 표현식 하나를
     * {@link #DYNAMIC_STATUS} 한 자리로 세고 구체적인 400·415·503은 MockMvc 테스트가 고정한다.
     */
    private static List<String> scan(String rawSource) {
        List<String> sites = new ArrayList<>(scan(rawSource, "new ApiException"));
        sites.addAll(scan(rawSource, "ApiException.external"));
        sites.addAll(scan(rawSource, "ApiException.unexpected"));
        return sites;
    }

    private static List<String> scan(String rawSource, String marker) {
        String source = withoutComments(rawSource);
        List<String> sites = new ArrayList<>();
        int cursor = 0;
        while (true) {
            int found = source.indexOf(marker, cursor);
            if (found < 0) {
                return sites;
            }
            int openParen = source.indexOf('(', found + marker.length());
            if (openParen < 0) {
                return sites;
            }
            List<String> arguments = arguments(source, openParen);
            String status = arguments.isEmpty() ? "" : arguments.get(0);
            String detail = arguments.size() > 1 ? arguments.get(1) : "";
            if (!status.isBlank()) {
                String recordedStatus = status.matches("\\d+") ? status : DYNAMIC_STATUS;
                sites.add(recordedStatus + "|"
                        + (isStringLiteral(detail) ? unquote(detail) : DYNAMIC));
            }
            cursor = openParen + 1;
        }
    }

    /**
     * 코드가 아닌 것을 지운다 — 주석과 <b>텍스트 블록의 내용</b>이다.
     *
     * <p>한 줄 문자열은 인자 추출에 필요하므로 그대로 두지만, 텍스트 블록은 detail 로 쓰이지 않고
     * <b>SQL 이 잔뜩 들어 있다.</b> 남겨 두면 그 안의 문구가 오류 지점으로 잡힌다 — 이 검사기의
     * 반증 테스트가 실제로 그것을 먼저 잡았다. 빈 문자열로 바꿔 인자 자리는 유지한다.
     */
    private static String withoutComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int i = 0;
        while (i < source.length()) {
            if (source.startsWith("\"\"\"", i)) {
                out.append("\"\"");
                i = endOfStringLiteral(source, i);
            } else if (source.charAt(i) == '"') {
                int end = endOfStringLiteral(source, i);
                out.append(source, i, end);
                i = end;
            } else if (source.startsWith("//", i)) {
                int end = source.indexOf('\n', i);
                i = end < 0 ? source.length() : end;
            } else if (source.startsWith("/*", i)) {
                int end = source.indexOf("*/", i + 2);
                i = end < 0 ? source.length() : end + 2;
            } else if (source.charAt(i) == '\'') {
                i = endOfCharLiteral(source, i);
            } else {
                out.append(source.charAt(i));
                i++;
            }
        }
        return out.toString();
    }

    /** 여는 괄호에서 매칭 괄호까지를 최상위 쉼표로 가른다. */
    private static List<String> arguments(String source, int openParen) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = openParen + 1;
        int i = openParen;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '"') {
                i = endOfStringLiteral(source, i);
                continue;
            }
            if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
                if (depth == 0) {
                    parts.add(source.substring(start, i).trim());
                    return parts;
                }
            } else if (c == ',' && depth == 1) {
                parts.add(source.substring(start, i).trim());
                start = i + 1;
            }
            i++;
        }
        throw new IllegalStateException("괄호가 닫히지 않았다: " + source.substring(openParen,
                Math.min(source.length(), openParen + 80)));
    }

    private static int endOfStringLiteral(String source, int start) {
        if (source.startsWith("\"\"\"", start)) {
            int end = source.indexOf("\"\"\"", start + 3);
            return end < 0 ? source.length() : end + 3;
        }
        int i = start + 1;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '"') {
                return i + 1;
            }
            i++;
        }
        return source.length();
    }

    private static int endOfCharLiteral(String source, int start) {
        int i = start + 1;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '\'') {
                return i + 1;
            }
            i++;
        }
        return source.length();
    }

    private static boolean isStringLiteral(String argument) {
        return argument.length() >= 2
                && argument.startsWith("\"")
                && argument.endsWith("\"")
                && !argument.startsWith("\"\"\"");
    }

    private static String unquote(String literal) {
        return literal.substring(1, literal.length() - 1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\");
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static Map.Entry<String, Coverage> covered(
            String site, int occurrences, String testClass) {
        return entry(site, new Coverage(occurrences, testClass, null));
    }

    private static Map.Entry<String, Coverage> excluded(
            String site, int occurrences, String reason) {
        return entry(site, new Coverage(occurrences, null, reason));
    }
}

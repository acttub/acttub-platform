package com.acttub.actingapi.notification.push.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PushServiceTest {

    private final RecordingRepository tokens = new RecordingRepository();
    private final RecordingSender sender = new RecordingSender();
    private final RecordingFailureReporter failures = new RecordingFailureReporter();
    private final PushService service = new PushService(tokens, (user, kind, reminderKind, templateId, platform, version) -> { }, sender, failures,
            Runnable::run, "1.1.4");

    @Test
    void analysisCompletionSendsToEveryDeviceOfTheSessionOwner() {
        UUID sessionId = UUID.randomUUID();
        tokens.forSession = List.of(
                new PushTarget("ExponentPushToken[aaa]", "ko"),
                new PushTarget("ExponentPushToken[bbb]", "ko"));

        service.onAnalysisComplete(sessionId, UUID.randomUUID());

        assertThat(sender.sent).hasSize(2);
        assertThat(sender.sent)
                .extracting(PushMessage::to)
                .containsExactly("ExponentPushToken[aaa]", "ExponentPushToken[bbb]");
        // 앱(analysisPushTarget)이 이 두 키로 완료 푸시를 알아보고, 탭하면 그 회차를 연다(SOMA-844).
        assertThat(sender.sent)
                .allSatisfy(message -> assertThat(message.data())
                        .isEqualTo(Map.of("kind", "analysis_complete", "practice_id", sessionId.toString())));
        assertThat(sender.sent.getFirst().title()).isNotBlank();
        assertThat(sender.sent.getFirst().body()).isNotBlank();
    }

    /** 단말의 말이 비었거나(옛 토큰) 공백뿐이거나 ko 면 한국어, 그 밖에는 영어 문구다. */
    @Test
    void analysisCompletionCopyFollowsTheDeviceLocale() {
        tokens.forSession = java.util.Arrays.asList(
                new PushTarget("null", null),
                new PushTarget("empty", ""),
                new PushTarget("blank", "  "),
                new PushTarget("ko", "ko"),
                new PushTarget("en", "en"));

        service.onAnalysisComplete(UUID.randomUUID(), UUID.randomUUID());

        assertThat(sender.sent).extracting(PushMessage::title).containsExactly(
                "분석이 끝났어요", "분석이 끝났어요", "분석이 끝났어요", "분석이 끝났어요", "Your analysis is ready");
        assertThat(sender.sent).extracting(PushMessage::body).containsExactly(
                "질문이 준비됐어요. 이어서 확인해 볼까요?",
                "질문이 준비됐어요. 이어서 확인해 볼까요?",
                "질문이 준비됐어요. 이어서 확인해 볼까요?",
                "질문이 준비됐어요. 이어서 확인해 볼까요?",
                "The coach has questions waiting. Shall we pick it up?");
    }

    @Test
    void analysisCompletionWithoutTokensSendsNothing() {
        tokens.forSession = List.of();

        service.onAnalysisComplete(UUID.randomUUID(), UUID.randomUUID());

        // 토큰이 없으면(등록 안 함·권한 거부·분석 완료 토글 꺼짐) 발송 자체를 시도하지 않는다.
        assertThat(sender.sent).isEmpty();
        assertThat(sender.calls).isZero();
    }

    @Test
    @DisplayName("account.notification: Expo 가 \"등록되지 않은 기기\"로 답하면 그 토큰 행을 지운다")
    void unregisteredDevicesAreForgotten() {
        tokens.forSession = List.of(new PushTarget("ExponentPushToken[alive]", "ko"), new PushTarget("ExponentPushToken[gone]", "ko"));
        sender.unregistered = List.of("ExponentPushToken[gone]");

        service.onAnalysisComplete(UUID.randomUUID(), UUID.randomUUID());

        assertThat(tokens.removed).containsExactly("ExponentPushToken[gone]");
    }

    @Test
    @DisplayName("account.notification: 발송이 어떻게 실패해도 분석 완료 처리로 예외가 새지 않고, 실패는 보고된다")
    void aFailingSendNeverReachesTheAnalysisCompletion() {
        tokens.forSession = List.of(new PushTarget("ExponentPushToken[aaa]", "ko"));
        sender.failure = new IllegalStateException("expo is down");

        assertThatCode(() -> service.onAnalysisComplete(UUID.randomUUID(), UUID.randomUUID())).doesNotThrowAnyException();

        assertThat(failures.contexts()).containsExactly("PushService.onAnalysisComplete");
    }

    @Test
    @DisplayName("다 된 발음 보고서는 그 사람의 새 앱 단말에 회차 id 를 실어 한 번 보낸다(SOMA-1169)")
    void pronunciationReportReadySendsTheSessionToNewAppDevices() {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        tokens.forUser = List.of(new PushTarget("ko-token", "ko"), new PushTarget("en-token", "en"));

        service.onPronunciationReportReady(userId, sessionId);

        assertThat(tokens.askedUser).isEqualTo(userId);
        assertThat(tokens.askedMinVersion).isEqualTo("1.1.4");
        assertThat(sender.sent).extracting(PushMessage::title)
                .containsExactly("발음 보고서가 나왔어요", "Your pronunciation report is ready");
        assertThat(sender.sent).allSatisfy(message -> assertThat(message.data())
                .isEqualTo(Map.of("kind", "pronunciation_report_ready", "session_id", sessionId.toString())));
        assertThat(sender.sent).allSatisfy(message -> assertThat(message.body()).isNotBlank());
    }

    @Test
    @DisplayName("발음 보고서 알림은 받을 단말이 없으면 보내지 않고, 실패는 보고만 한다")
    void pronunciationReportReadyIsQuietWithoutDevicesAndNeverThrows() {
        service.onPronunciationReportReady(UUID.randomUUID(), UUID.randomUUID());
        assertThat(sender.calls).isZero();

        tokens.forUser = List.of(new PushTarget("ko-token", "ko"));
        sender.failure = new IllegalStateException("expo down");
        assertThatCode(() -> service.onPronunciationReportReady(UUID.randomUUID(), UUID.randomUUID())).doesNotThrowAnyException();
        assertThat(failures.contexts()).containsExactly("PushService.onPronunciationReportReady");
    }

    @Test
    @DisplayName("새 1:1 메시지 알림은 받는 사람의 단말 전부에 대화 id 를 싣고, 본문은 싣지 않는다(SOMA-1039)")
    void directMessageSendsTheConversationIdWithoutTheBody() {
        UUID recipient = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();
        tokens.forUser = List.of(new PushTarget("ko-token", "ko"), new PushTarget("en-token", "en"));

        service.onDirectMessage(recipient, conversation, "배우A");

        assertThat(tokens.askedUser).isEqualTo(recipient);
        assertThat(sender.sent).extracting(PushMessage::title).containsExactly("새 메시지", "New message");
        assertThat(sender.sent).extracting(PushMessage::body)
                .containsExactly("배우A님이 메시지를 보냈어요.", "배우A sent you a message.");
        assertThat(sender.sent).allSatisfy(message -> assertThat(message.data())
                .isEqualTo(Map.of("kind", "direct_message", "conversation_id", conversation.toString())));

        sender.failure = new IllegalStateException("expo down");
        assertThatCode(() -> service.onDirectMessage(recipient, conversation, "배우A")).doesNotThrowAnyException();
        assertThat(failures.contexts()).containsExactly("PushService.onDirectMessage");
    }

    @Test
    @DisplayName("요청 안에서 생긴 알림(새 메시지·초대 보상)은 보내기를 맡기고 바로 돌아온다. 맡길 자리가 없으면 버리고 보고하며 밖으로 던지지 않는다")
    void notificationsRaisedInsideARequestAreSentInTheBackground() {
        tokens.forUser = List.of(new PushTarget("ExponentPushToken[ko]", "ko"));
        List<Runnable> queued = new ArrayList<>();
        PushService background = service(queued::add);

        background.onDirectMessage(UUID.randomUUID(), UUID.randomUUID(), "니나");
        background.onInviteRewarded(UUID.randomUUID(), true);

        assertThat(sender.calls).as("부른 쪽은 보내기 전에 돌아온다").isZero();
        queued.forEach(Runnable::run);
        assertThat(sender.sent).hasSize(2);

        PushService full = service(send -> {
            throw new RejectedExecutionException("queue is full");
        });
        assertThatCode(() -> full.onDirectMessage(UUID.randomUUID(), UUID.randomUUID(), "니나")).doesNotThrowAnyException();
        assertThat(sender.sent).hasSize(2);
        assertThat(failures.reports()).hasSize(1);
    }

    private PushService service(Executor background) {
        return new PushService(tokens, (user, kind, reminderKind, templateId, platform, version) -> { }, sender, failures,
                background, "1.1.4");
    }

    @Test
    void knownPlatformsAreExactlyIosAndAndroid() {
        // 컨트롤러 검증이 이 집합을 본다 — 넓히면 계약(allowableValues)도 함께 넓혀야 한다.
        assertThat(PushService.PLATFORMS).containsExactlyInAnyOrder("ios", "android");
    }

    @Test
    @DisplayName("친구 초대 보상은 받은 사람의 단말 전부에 역할별 문구로 한 번 보내고, 상대를 알아볼 값은 싣지 않는다(SOMA-865)")
    void inviteRewardSendsRoleSpecificCopyToTheReceiver() {
        UUID inviter = UUID.randomUUID();
        tokens.forUser = List.of(new PushTarget("ExponentPushToken[ko]", "ko"), new PushTarget("ExponentPushToken[en]", "en"));

        service.onInviteRewarded(inviter, true);

        assertThat(tokens.askedUser).isEqualTo(inviter);
        assertThat(sender.sent).extracting(PushMessage::title)
                .containsExactly("친구가 첫 연습을 끝냈어요", "Your friend finished their first practice");
        assertThat(sender.sent).allSatisfy(message -> assertThat(message.data()).isEqualTo(Map.of("kind", "invite_reward")));

        sender.sent.clear();
        service.onInviteRewarded(UUID.randomUUID(), false);
        assertThat(sender.sent).extracting(PushMessage::title).containsExactly("Pro 1개월을 받았어요", "You got 1 month of Pro");
    }

    @Test
    @DisplayName("친구 초대 보상 알림의 실패는 보고만 하고 밖으로 내보내지 않는다")
    void inviteRewardFailureIsReportedNotThrown() {
        tokens.forUser = List.of(new PushTarget("ExponentPushToken[ko]", "ko"));
        sender.failure = new IllegalStateException("expo down");

        assertThatCode(() -> service.onInviteRewarded(UUID.randomUUID(), false)).doesNotThrowAnyException();
        assertThat(failures.contexts()).containsExactly("PushService.onInviteRewarded");
    }

    private static final class RecordingRepository implements PushTokenRepository {
        private List<PushTarget> forSession = List.of();
        private List<PushTarget> forUser = List.of();
        private UUID askedUser;
        private String askedMinVersion;
        private final List<String> registered = new ArrayList<>();
        private final List<String> removed = new ArrayList<>();

        @Override
        public void register(UUID userId, String token, String platform, String appVersion) {
            registered.add(token);
        }

        @Override
        public void unregister(String token) {
            removed.add(token);
        }

        @Override
        public List<PushTarget> analysisDoneTargets(UUID sessionId) {
            return forSession;
        }

        @Override
        public List<PushTarget> inviteRewardTargets(UUID userId) {
            askedUser = userId;
            return forUser;
        }

        @Override
        public List<PushTarget> pronunciationReportTargets(UUID userId, String minAppVersion) {
            askedUser = userId;
            askedMinVersion = minAppVersion;
            return forUser;
        }

        @Override
        public List<PushTarget> directMessageTargets(UUID userId) {
            askedUser = userId;
            return forUser;
        }
    }

    private static final class RecordingSender implements PushSender {
        private final List<PushMessage> sent = new ArrayList<>();
        private List<String> unregistered = List.of();
        private RuntimeException failure;
        private int calls;

        @Override
        public List<String> send(List<PushMessage> messages) {
            calls++;
            if (failure != null) {
                throw failure;
            }
            sent.addAll(messages);
            return unregistered;
        }
    }
}

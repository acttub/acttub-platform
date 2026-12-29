package com.acttub.actingapi.billing.billing.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.app.Coach;
import com.acttub.actingapi.coaching.coach.app.CoachFreeReplies;
import com.acttub.actingapi.coaching.coach.app.CoachMemory;
import com.acttub.actingapi.coaching.coach.app.CoachProfile;
import com.acttub.actingapi.coaching.coach.app.ConversationRepository;
import com.acttub.actingapi.coaching.coach.app.ConversationService;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.acttub.actingapi.coaching.coach.domain.ReplyBudget;

/**
 * 무료 코칭 답 상한(SOMA-1131)은 무료 한도 판정({@link ProStatus#freeLimited})을 그대로 따른다. 판정은 billing
 * adapter 의 BillingCoachFreeReplies 와 같다(freeLimited 면 7).
 */
class FreeCoachRepliesTest {
    final MutableClock clock = new MutableClock(Instant.parse("2026-12-10T01:00:00Z"));
    final InMemoryBillingRepository repository = new InMemoryBillingRepository();
    final UUID user = UUID.randomUUID();
    final ProStatus proStatus = new ProStatus(new BillingSettings(true, false, true, "https://dev.acttub.com",
            "https://acttub.com/pricing/result", FreeLimitsTest.CLIENT, FreeLimitsTest.SECRET), repository, clock);
    final ConversationService conversations = new ConversationService(mock(ConversationRepository.class), mock(Coach.class),
            clock, null, mock(CoachProfile.class), mock(CoachMemory.class), new RecordingFailureReporter(), null)
            .withFreeReplies(userId -> proStatus.freeLimited(userId) ? 7 : 0);

    @Test
    @DisplayName("무료 회원의 코칭은 8번에서 끝난다")
    void freeMembersGetTheShortConversation() {
        assertThat(conversations.replyLimit(user)).isEqualTo(8);
    }

    @Test
    @DisplayName("Pro 는 상한 24 그대로다")
    void proKeepsTheFullConversation() {
        repository.grant(user, clock.instant().minusSeconds(60), clock.instant().plusSeconds(60));
        assertThat(CoachFreeReplies.coachReplyCap(userId -> proStatus.freeLimited(userId) ? 7 : 0, user)).isZero();
        assertThat(conversations.replyLimit(user)).isEqualTo(ReplyBudget.THREE_LAYERS);
    }
}

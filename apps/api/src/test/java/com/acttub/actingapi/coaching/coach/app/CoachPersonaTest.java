package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CoachPersonaTest {

    private static final String PROFILE = "[길이] 100\n[이 배우에게 맞춘 코칭]\n이 배우는 이유를 함께 들을 때 납득했다.";

    @Test
    void theCoachingProfileLengthIsBoundedAndOnlyKoreanConversationsGetIt() {
        assertThat(profile(PROFILE).replyLength()).isEqualTo(new ReplyLength(90, 100));
        assertThat(profile(PROFILE.replace("[길이] 100", "[길이] 300")).replyLength().limit()).isEqualTo(160);
        assertThat(profile(PROFILE.replace("[길이] 100", "[길이] 20")).replyLength().limit()).isEqualTo(60);
        assertThat(CoachPersona.ofProfile(ActorCoaching.parse(PROFILE), false).text()).isEmpty();
        assertThat(CoachPersona.ofProfile(null, true).text()).isEmpty();
        assertThat(CoachPersona.ofProfile(null, true).replyLength()).isEqualTo(ReplyLength.SHORT);
    }

    @Test
    void anAdvisorsLengthLineIsTakenAsWrittenAndNeverShown() {
        CoachPersona korean = new CoachPersona("advisor-1", "[길이] 100\n[이 배우에게 맞춘 코칭]\n글");
        assertThat(korean.text()).isEqualTo("[이 배우에게 맞춘 코칭]\n글");
        assertThat(korean.replyLength().limit()).isEqualTo(100);
        CoachPersona english = new CoachPersona("advisor-1", "[length] 160\n[Coaching tailored to this actor]\ntext");
        assertThat(english.text()).isEqualTo("[Coaching tailored to this actor]\ntext");
        assertThat(english.replyLength().limit()).isEqualTo(160);
    }

    @Test
    void anActorWithoutPersonalTextGetsTheCommonLimit() {
        assertThat(CoachPersona.NONE.isEmpty()).isTrue();
        assertThat(CoachPersona.NONE.text()).isEmpty();
        assertThat(CoachPersona.NONE.shortenNote()).isEmpty();
        assertThat(CoachPersona.NONE.replyLength()).isEqualTo(ReplyLength.SHORT);
    }

    private static CoachPersona profile(String text) {
        return CoachPersona.ofProfile(ActorCoaching.parse(text), true);
    }
}

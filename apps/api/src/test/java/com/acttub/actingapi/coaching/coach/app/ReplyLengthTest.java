package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter;
import com.acttub.actingapi.coaching.coach.domain.PurposeRouter.Purpose;
import com.acttub.actingapi.coaching.coach.domain.PurposeRouter.Turn;
import org.junit.jupiter.api.Test;

class ReplyLengthTest {

    @Test
    void theLongestLengthWrittenInThePromptIsTheTargetAndALittleMoreIsLeftAlone() {
        assertThat(ReplyLength.in("버튼은 15자 안쪽.\n모양: 두 문장, 90자 안쪽.")).isEqualTo(new ReplyLength(90, 108));
        assertThat(ReplyLength.in("질문 한 문장. 30자 안쪽.")).as("짧게 시킨 말은 화면이 차는 길이까지 둔다").isEqualTo(ReplyLength.SHORT);
        assertThat(ReplyLength.in("두 문장 합쳐 60자 안쪽.")).isEqualTo(ReplyLength.SHORT);
        assertThat(ReplyLength.in("길이를 정하지 않은 지시")).isEqualTo(ReplyLength.SHORT);
    }

    /** 지시대로 쓴 답을 서버가 다시 줄이면 들린 것이나 이유가 빠진다. */
    @Test
    void repliesWrittenAsLongAsThePromptAsksAreNotShortened() {
        assertThat(PurposeLoop.replyLength(Purpose.READING, null).target()).isEqualTo(90);
        assertThat(PurposeLoop.replyLength(Purpose.READING, step(Purpose.READING, "try")).target()).isEqualTo(90);
        assertThat(PurposeLoop.replyLength(Purpose.READING, step(Purpose.READING, "wrap")).target()).isEqualTo(120);
        assertThat(PurposeLoop.replyLength(Purpose.CHARACTER, step(Purpose.CHARACTER, "cell")).target()).isEqualTo(70);
        assertThat(PurposeLoop.replyLength(Purpose.STUCK, step(Purpose.STUCK, "wrap")).target()).isEqualTo(110);
        assertThat(PurposeLoop.replyLength(Purpose.TALK_STUCK, Turn.directing(Purpose.TALK_STUCK, "답", false, null, true)).target())
                .as("연습용 대사까지 지어 주는 말").isEqualTo(120);
        assertThat(ReplyLength.in(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.POINT_OUT, null)).target()).isEqualTo(160);
        assertThat(ReplyLength.in(DirectVideoPrompts.continueTask()).target()).isEqualTo(80);
    }

    @Test
    void answeringSomethingAskedAlongTheWayMakesRoomForTheAnswer() {
        Turn line = step(Purpose.STUCK, "line");
        Turn asked = new Turn(line.purpose(), line.step(), line.doing(), true, false, "답", false, null, true, false, false);
        assertThat(PurposeLoop.replyLength(Purpose.STUCK, line)).isEqualTo(ReplyLength.SHORT);
        assertThat(PurposeLoop.replyLength(Purpose.STUCK, asked).target()).isEqualTo(110);
    }

    private static Turn step(Purpose purpose, String step) {
        return Turn.moving(purpose, step, "답", false, null);
    }
}

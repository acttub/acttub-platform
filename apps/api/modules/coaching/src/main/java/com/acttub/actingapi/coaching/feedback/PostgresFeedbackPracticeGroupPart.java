package com.acttub.actingapi.coaching.feedback;

import java.util.EnumSet;
import java.util.Set;

import com.acttub.actingapi.coaching.practice.ErasedPracticeGroup;
import com.acttub.actingapi.coaching.practice.PracticeGroupErasurePart;
import com.acttub.actingapi.coaching.practice.PracticeGroupErasureStep;
import org.springframework.stereotype.Repository;

/**
 * 연습을 지울 때 그 묶음의 의견에서 연락처를 비우고 본문은 보관 계정에 넘긴다 (practice.library 「연습 삭제」, practice.feedback).
 *
 * <p>트랜잭션을 열지 않는다 — 연습을 지우는 트랜잭션에 참여한다.
 */
@Repository
class PostgresFeedbackPracticeGroupPart implements PracticeGroupErasurePart {
    private final FeedbackRepository feedback;

    PostgresFeedbackPracticeGroupPart(FeedbackRepository feedback) {
        this.feedback = feedback;
    }

    @Override
    public Set<PracticeGroupErasureStep> steps() {
        return EnumSet.of(PracticeGroupErasureStep.PRACTICE_FEEDBACK);
    }

    @Override
    public void erase(PracticeGroupErasureStep step, ErasedPracticeGroup group) {
        feedback.handOver(group.practiceIds(), group.keeper(), group.now());
    }
}

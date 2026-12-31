package com.acttub.actingapi.coaching.feedback;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountErasure;
import com.acttub.actingapi.account.auth.AccountErasureStep;
import com.acttub.actingapi.account.auth.ClosingAccount;
import com.acttub.actingapi.account.transfer.ExitSurveyOwnership;
import org.springframework.stereotype.Repository;

/** 이관은 설문의 주인만 바꾼다. 탈퇴는 본문을 남기고 연락처를 비운다. */
@Repository
class PostgresFeedbackAccountErasure implements AccountErasure, ExitSurveyOwnership {
    private final FeedbackRepository feedback;

    PostgresFeedbackAccountErasure(FeedbackRepository feedback) {
        this.feedback = feedback;
    }

    @Override
    public void reassign(UUID from, UUID to) {
        feedback.reassign(from, to);
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.PRACTICE_FEEDBACK);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        feedback.clearContacts(account.userId(), account.now());
        return List.of();
    }
}

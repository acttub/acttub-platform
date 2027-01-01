package com.acttub.actingapi.coaching.coach;

import java.util.Optional;

import com.acttub.actingapi.account.auth.AccountFacts;
import com.acttub.actingapi.account.auth.AdvisorFiles;
import org.springframework.stereotype.Component;

/** 자문위원 계정이면 그 사람의 코칭 글을 준다(SOMA-622). 목록과 글은 {@link AdvisorFiles} 가 읽는다. */
@Component
class AdvisorCoachPersonas implements CoachPersonas {
    private final AccountFacts accounts;
    private final AdvisorFiles advisors;

    AdvisorCoachPersonas(AccountFacts accounts, AdvisorFiles advisors) {
        this.accounts = accounts;
        this.advisors = advisors;
    }

    @Override
    public String assign(CoachSessionSnapshot session) {
        if (session.userId() == null) return "";
        return accounts.email(session.userId()).flatMap(advisors::id).orElse("");
    }

    @Override
    public Optional<String> text(String id, boolean korean) {
        return advisors.text(id, korean);
    }
}

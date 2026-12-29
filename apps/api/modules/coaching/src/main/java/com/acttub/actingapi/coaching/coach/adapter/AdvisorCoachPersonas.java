package com.acttub.actingapi.coaching.coach.adapter;

import java.util.Optional;

import com.acttub.actingapi.account.auth.app.AccountFacts;
import com.acttub.actingapi.account.auth.app.AdvisorFiles;
import com.acttub.actingapi.coaching.coach.app.CoachPersonas;
import com.acttub.actingapi.coaching.coach.app.CoachSessionSnapshot;
import org.springframework.stereotype.Component;

/** 자문위원 계정이면 그 사람의 코칭 글을 준다(SOMA-622). 목록과 글은 서버 폴더({@link AdvisorFiles})에 있다. */
@Component
class AdvisorCoachPersonas implements CoachPersonas {

    private final AccountFacts accounts;
    private final AdvisorFiles advisors;

    AdvisorCoachPersonas(AccountFacts accounts, AdvisorFiles advisors) {
        this.accounts = accounts;
        this.advisors = advisors;
    }

    /** 글이 없는 자문위원은 배정하지 않는다. 일반 배우처럼 맞춤 코칭을 받을 수 있게 한다. */
    @Override
    public String assign(CoachSessionSnapshot session) {
        if (session.userId() == null) return "";
        return accounts.email(session.userId()).flatMap(advisors::id)
                .filter(id -> advisors.text(id, true).isPresent()).orElse("");
    }

    @Override
    public Optional<String> text(String id, boolean korean) {
        return advisors.text(id, korean);
    }
}

package com.acttub.actingapi.community.message.adapter.db;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountErasure;
import com.acttub.actingapi.account.auth.app.AccountErasureStep;
import com.acttub.actingapi.account.auth.app.ClosingAccount;
import org.springframework.stereotype.Repository;

/**
 * 계정을 닫을 때 1:1 메시지에서 하는 일 (account.withdraw, SOMA-1039).
 *
 * <p>탈퇴에서 고칠 것이 없다. 대화와 메시지 행은 상대의 대화방을 깨지 않게 남고, 상대 화면에는 "탈퇴한 사용자"로 보인다
 * (이름은 행에 복사하지 않고 profile 에서 읽으므로 탈퇴하면 그 표시로 바뀐다). 탈퇴한 상대에게는 보낼 수 없다.
 *
 * <p>만 14세 미만 닫기가 계정 행을 지우면 그 계정이 낀 대화와 메시지는 외래 키({@code ON DELETE CASCADE}, V108)로 함께
 * 지워진다. 외래 키 없이 계정을 가리키는 행이 없어 {@link #eraseWithAccountRow} 도 할 일이 없다.
 */
@Repository
class PostgresMessageAccountErasure implements AccountErasure {

    @Override
    public Set<AccountErasureStep> steps() {
        return Set.of();
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        return List.of();
    }
}

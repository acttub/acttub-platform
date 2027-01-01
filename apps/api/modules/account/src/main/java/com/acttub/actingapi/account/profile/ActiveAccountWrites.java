package com.acttub.actingapi.account.profile;

import java.util.UUID;
import java.util.function.Supplier;

import com.acttub.actingapi.account.auth.AccountRowLock;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 프로필과 가입 정보를 쓰는 트랜잭션은 탈퇴와 같은 계정 행을 먼저 잠근다.
 * 탈퇴가 먼저 끝났으면 이름, 사진 키, 유입 기록을 다시 만들지 않는다.
 */
@Component
class ActiveAccountWrites {
    private final AccountRowLock accounts;
    private final TransactionTemplate transaction;

    ActiveAccountWrites(AccountRowLock accounts, PlatformTransactionManager transactions) {
        this.accounts = accounts;
        this.transaction = new TransactionTemplate(transactions);
    }

    /** 회원이 없거나 닫혔으면 null을 돌려준다. */
    <T> T execute(UUID userId, Supplier<T> write) {
        return transaction.execute(status -> accounts.lockActive(userId) ? write.get() : null);
    }

    /** 이미 값이 있어 쓰지 않았어도 활성 계정이면 성공이다. */
    boolean run(UUID userId, Runnable write) {
        return Boolean.TRUE.equals(execute(userId, () -> {
            write.run();
            return true;
        }));
    }
}

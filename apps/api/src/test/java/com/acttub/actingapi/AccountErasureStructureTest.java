package com.acttub.actingapi;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.acttub.actingapi.support.ProductionClasses;
import com.acttub.actingapi.account.auth.AccountErasure;
import com.acttub.actingapi.account.auth.DeletedPracticeAccount;
import com.acttub.actingapi.coaching.practice.PracticeGroupErasurePart;
import com.acttub.actingapi.library.video.SharedVideos;
import com.tngtech.archunit.core.domain.JavaClasses;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;

/**
 * 계정을 닫을 때 자기 몫을 지우는 구현({@link AccountErasure})은 트랜잭션을 열지 않는다 (ADR-040, apps/api/CONTRACT.md §6-8).
 *
 * <p>구현이 자기 {@code TransactionTemplate} 이나 {@code @Transactional(REQUIRES_NEW)} 로 따로 커밋하면, 뒤의 구현이 실패해
 * 탈퇴가 되돌아가도 그 기능의 자료만 지워진 채 남는다. 실제로 되돌아가는지는 {@code AccountErasureRollbackIT} 가 본다.
 */
class AccountErasureStructureTest {

    private static final JavaClasses CLASSES = ProductionClasses.get();

    @Test
    @DisplayName("AccountErasure 구현은 Spring 의 트랜잭션 타입(TransactionTemplate, @Transactional 등)에 기대지 않는다")
    void erasuresNeverOpenATransaction() {
        assertThat(CLASSES.stream().filter(type -> type.isAssignableTo(AccountErasure.class) && !type.isInterface()))
                .as("규칙이 볼 구현이 없으면 아래 규칙이 조용히 통과한다")
                .isNotEmpty();

        noClasses()
                .that().implement(AccountErasure.class)
                .should().dependOnClassesThat().resideInAPackage("org.springframework.transaction..")
                .because("계정을 닫는 트랜잭션에 참여해야 한다. 따로 커밋하면 일부만 지워진 계정이 남는다")
                .check(CLASSES);
    }

    @Test
    @DisplayName("연습 삭제에서 다른 기능이 맡는 몫(PracticeGroupErasurePart, 영상, 보관 계정)도 Spring 의 트랜잭션 타입에 기대지 않는다")
    void practiceGroupPartsNeverOpenATransaction() {
        for (Class<?> port : List.of(PracticeGroupErasurePart.class, SharedVideos.class, DeletedPracticeAccount.class)) {
            // Spring Data의 창구는 저장소 인터페이스가 상속하고 실행 시 프록시가 구현한다.
            assertThat(CLASSES.stream().filter(type -> type.isAssignableTo(port))
                    .filter(type -> !type.isInterface() || type.isAssignableTo(Repository.class)))
                    .as("%s 의 구현이 없으면 아래 규칙이 조용히 통과한다", port.getSimpleName())
                    .isNotEmpty();

            noClasses()
                    .that().areAssignableTo(port)
                    .should().dependOnClassesThat().resideInAPackage("org.springframework.transaction..")
                    .because("연습을 지우는 트랜잭션에 참여해야 한다. 따로 커밋하면 반만 지워진 묶음이 남는다")
                    .check(CLASSES);
        }
    }
}

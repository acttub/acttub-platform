package com.acttub.actingapi.coaching.practice;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code coaching_rewards}(V106, SOMA-1067) — 보상형 광고로 받은 무료 코칭 1회. AdMob 서버 측 확인 콜백 하나가 한 줄이고
 * {@code transaction_id} 가 PK 라 같은 콜백이 다시 와도 한 번만 지급한다.
 *
 * <p>넣기는 HQL의 {@code INSERT … ON CONFLICT DO NOTHING}(CONTRACT §5-2)이고, 세기·확인·탈퇴 파기는 HQL 이다.
 */
@Entity
@Table(name = "coaching_rewards")
class CoachingRewardEntity {

    @Id
    @Column(nullable = false)
    private String transactionId;

    @Column(nullable = false)
    private UUID userId;

    @Column(nullable = false)
    private UUID requestId;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

}

package com.acttub.actingapi.coaching.feedback;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 전에 받은 설문의 본문을 남기고 연락처만 비운다. 이관·탈퇴·연습 삭제는 호출자의 트랜잭션에 참여한다. */
interface FeedbackRepository extends Repository<PracticeFeedbackEntity, UUID> {
    Duration RETENTION = Duration.ofDays(90);

    /** 일일 정리만 별도 호출이다. 받아 둔 연락처가 더 이상 없으면 이 작업도 걷는다. */
    @Transactional
    default int purgeExpired(Instant now) {
        return clearExpired(now.minus(RETENTION), now);
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update PracticeFeedbackEntity f
            set f.contactEmail = null, f.contactPhone = null, f.updatedAt = :now
            where f.createdAt < :cutoff
              and (f.contactEmail is not null or f.contactPhone is not null)
            """)
    int clearExpired(Instant cutoff, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update PracticeFeedbackEntity f set f.userId = :to, f.updatedAt = instant where f.userId = :from
            """)
    void reassign(UUID from, UUID to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update PracticeFeedbackEntity f
            set f.contactEmail = null, f.contactPhone = null, f.updatedAt = :now
            where f.userId = :userId
              and (f.contactEmail is not null or f.contactPhone is not null)
            """)
    void clearContacts(UUID userId, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update PracticeFeedbackEntity f
            set f.contactEmail = null, f.contactPhone = null, f.userId = :keeper, f.updatedAt = :now
            where f.practiceId in :practiceIds
            """)
    void handOver(List<UUID> practiceIds, UUID keeper, Instant now);
}

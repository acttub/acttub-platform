package com.acttub.actingapi.content.support;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 문의의 Postgres 구현 — {@code support_inquiries} (V63). */
@Repository
public class SupportInquiryStore {

    private final SupportInquiryJpaRepository inquiries;

    SupportInquiryStore(SupportInquiryJpaRepository inquiries) {
        this.inquiries = inquiries;
    }

    public void insert(NewInquiry inquiry, Instant now) {
        inquiries.save(new SupportInquiryEntity(inquiry.id(), inquiry.category(), inquiry.email(), inquiry.body(),
                inquiry.userId(), inquiry.client(), "open", now));
    }

    public List<Inquiry> listByUser(UUID userId, int limit) {
        return inquiries.listByUser(userId, Limit.of(limit)).stream().map(Inquiry::from).toList();
    }

    /**
     * UPDATE 가 행을 잡은 채 같은 트랜잭션에서 다시 읽는다 — 커밋까지 다른 운영자의 UPDATE 는 기다리므로 읽은 값은 방금 쓴
     * 값이다. HQL 에 {@code RETURNING} 이 없어 문장이 하나 는다(apps/api/CONTRACT.md §5-9).
     */
    @Transactional
    public Optional<Inquiry> setStatus(UUID id, String status) {
        if (inquiries.updateStatus(id, status) == 0) return Optional.empty();
        return inquiries.find(id).map(Inquiry::from);
    }

    public List<Inquiry> list(String status, int limit) {
        return inquiries.list(status, Limit.of(limit)).stream().map(Inquiry::from).toList();
    }

    /** @param userId 유효한 액세스 토큰이 붙어 왔을 때만. 비로그인이면 {@code null} */
    public record NewInquiry(UUID id, String category, String email, String body, UUID userId, String client) {
    }

    public record Inquiry(
            UUID id,
            String category,
            String email,
            String body,
            UUID userId,
            String client,
            String status,
            Instant createdAt) {
        static Inquiry from(SupportInquiryEntity row) {
            return new Inquiry(row.getId(), row.category, row.email, row.body, row.userId, row.client, row.status, row.createdAt);
        }
    }
}

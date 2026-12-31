package com.acttub.actingapi.billing.billing;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * ops 구독 화면(SOMA-963)이 읽는 장부. 사람은 가명(md5(user_id) 앞 8자리)·프로필 이름·닉네임으로만 싣고
 * 이메일·user id·카드·결제 키는 싣지 않는다. 팀 판정은 팀 이메일 목록과 팀 배우 가명 목록 둘 중 하나에 걸리면 팀이다.
 */
@Transactional(readOnly = true)
interface BillingAdminReader extends Repository<BillingSubscriptionEntity, UUID> {

    /** 팀 판정에 필요한 이메일과 아이디는 조회 결과에 싣지 않는다. */
    String TEAM = """
            team AS (
                SELECT id FROM users
                WHERE lower(btrim(COALESCE(email, ''))) = ANY(string_to_array(:teamEmails, ','))
                   OR left(md5(CAST(id AS text)), 8) = ANY(string_to_array(:teamActors, ','))
            )
            """;

    record SubscriptionRow(
            String actor,
            String name,
            String nickname,
            boolean team,
            Instant signedUpAt,
            String provider,
            String productId,
            String plan,
            int amount,
            String status,
            Instant periodStart,
            Instant periodEnd,
            Instant canceledAt,
            Instant createdAt,
            long paidAmount,
            long paidCount) {
    }

    record GrantRow(
            String actor,
            String name,
            String nickname,
            boolean team,
            String reason,
            Instant startsAt,
            Instant endsAt) {
    }

    /** 구독 장부 전부(만료 포함), 최근 구독 순. */
    @NativeQuery("WITH " + TEAM + """
            SELECT
                left(md5(CAST(s.user_id AS text)), 8) AS actor,
                NULLIF(btrim(profile.name), '') AS name,
                NULLIF(btrim(u.nickname), '') AS nickname,
                (s.user_id IN (SELECT id FROM team)) AS is_team,
                u.created_at AS signed_up_at,
                s.provider, s.store_product_id, s.plan, s.amount, s.status,
                s.current_period_start, s.current_period_end, s.canceled_at, s.created_at,
                COALESCE(paid.amount, 0) AS paid_amount,
                COALESCE(paid.n, 0) AS paid_count
            FROM billing_subscriptions AS s
            JOIN users AS u ON u.id = s.user_id
            LEFT JOIN user_profiles AS profile ON profile.user_id = s.user_id
            LEFT JOIN (
                SELECT subscription_id, sum(amount) AS amount, count(*) AS n
                FROM billing_payments WHERE status = 'done' GROUP BY subscription_id
            ) AS paid ON paid.subscription_id = s.id
            ORDER BY s.created_at DESC
            """)
    List<SubscriptionRow> subscriptions(String teamEmails, String teamActors);

    /** 카드 없이 준 Pro 기간(billing_pro_grants) 전부, 최근 끝나는 순. */
    @NativeQuery("WITH " + TEAM + """
            SELECT
                left(md5(CAST(g.user_id AS text)), 8) AS actor,
                NULLIF(btrim(profile.name), '') AS name,
                NULLIF(btrim(u.nickname), '') AS nickname,
                (g.user_id IN (SELECT id FROM team)) AS is_team,
                g.reason, g.starts_at, g.ends_at
            FROM billing_pro_grants AS g
            JOIN users AS u ON u.id = g.user_id
            LEFT JOIN user_profiles AS profile ON profile.user_id = g.user_id
            ORDER BY g.ends_at DESC, g.created_at DESC
            """)
    List<GrantRow> grants(String teamEmails, String teamActors);
}

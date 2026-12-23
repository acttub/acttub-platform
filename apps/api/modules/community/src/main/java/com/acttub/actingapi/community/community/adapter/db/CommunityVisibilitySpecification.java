package com.acttub.actingapi.community.community.adapter.db;

import java.util.Map;
import java.util.UUID;

/**
 * 커뮤니티 글·댓글 조회가 공유하는 차단 가시성 조건.
 *
 * <p>차단은 사람 단위 {@code user_blocks} 를 챌린지와 함께 쓴다(docs/specs/community). 챌린지와 같이 <b>어느 쪽으로든</b>
 * 차단이 있으면 서로의 글·댓글이 보이지 않는다. 0.1.0 전에 쌓인 {@code community_blocks} 는 옮기지 않고 그대로 읽어
 * 차단한 사람 쪽에서만 가린다(그때의 뜻이 그랬다).
 *
 * <p>익명 글·댓글은 <b>차단한 시각 뒤에 올라온 것만</b> 가린다(SOMA-1305). 차단 시각까지 올라온 것까지 가리면 차단해
 * 보고 사라지는 익명 글로 누가 썼는지 알 수 있고, 하나도 가리지 않으면 차단당한 사람이 익명으로 계속 말을 걸 수 있다. 서로
 * 차단했으면 차단 행 가운데 하나라도 글보다 먼저면 가리므로 이른 시각이 기준이 된다.
 */
final class CommunityVisibilitySpecification {
    private CommunityVisibilitySpecification() {
    }

    static Fragment notBlocked(String contentAlias, UUID viewerId) {
        if (viewerId == null) {
            return new Fragment("TRUE", Map.of());
        }
        return new Fragment("""
                (NOT EXISTS (
                    SELECT 1
                    FROM user_blocks community_visibility_block
                    WHERE ((community_visibility_block.blocker_id = CAST(:viewerId AS uuid)
                            AND community_visibility_block.blocked_id = %1$s.author_id)
                        OR (community_visibility_block.blocked_id = CAST(:viewerId AS uuid)
                            AND community_visibility_block.blocker_id = %1$s.author_id))
                      AND (NOT %1$s.anonymous OR %1$s.created_at > community_visibility_block.created_at)
                ) AND NOT EXISTS (
                    SELECT 1
                    FROM community_blocks community_legacy_block
                    WHERE community_legacy_block.blocker_id = CAST(:viewerId AS uuid)
                      AND community_legacy_block.blocked_id = %1$s.author_id
                      AND (NOT %1$s.anonymous OR %1$s.created_at > community_legacy_block.created_at)
                ))
                """.formatted(contentAlias).strip(), Map.of("viewerId", viewerId));
    }

    record Fragment(String sql, Map<String, ?> parameters) {
    }
}

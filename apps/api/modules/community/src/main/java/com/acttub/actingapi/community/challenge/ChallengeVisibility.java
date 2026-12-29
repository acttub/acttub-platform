package com.acttub.actingapi.community.challenge;

/** 집계는 공개 조건, 이름·검색·피드는 여기에 양방향 차단 조건을 더한다. */
final class ChallengeVisibility {
    private ChallengeVisibility() { }
    static final String ENTRY_FROM = """
            FROM challenge_entries e
            JOIN challenges ec ON ec.id=e.challenge_id
            JOIN users eu ON eu.id=e.user_id
            JOIN videos v ON v.id=e.video_id AND v.user_id=e.user_id
            LEFT JOIN user_profiles ep ON ep.user_id=e.user_id
            """;
    /** 얼굴 모자이크를 켠 참여작은 모자이크본이 준비돼야 공개다(준비 전·실패는 본인에게만 보인다). */
    static final String PUBLIC_ENTRY = """
            e.visibility='public' AND e.status='visible' AND eu.status='active' AND v.purged_at IS NULL
            AND ec.moderation='visible' AND ec.deleted_at IS NULL
            AND (NOT e.face_mosaic OR e.mosaic_status='ready')
            """;
    static final String UNBLOCKED = """
            NOT EXISTS (SELECT 1 FROM user_blocks b
              WHERE (b.blocker_id=CAST(:viewer AS uuid) AND b.blocked_id=e.user_id)
                 OR (b.blocked_id=CAST(:viewer AS uuid) AND b.blocker_id=e.user_id))
            """;

    static final String COMMENT_UNBLOCKED = """
            NOT EXISTS (SELECT 1 FROM user_blocks b
              WHERE (b.blocker_id=CAST(:viewer AS uuid) AND b.blocked_id=cm.user_id)
                 OR (b.blocked_id=CAST(:viewer AS uuid) AND b.blocker_id=cm.user_id))
            """;

    /** 댓글의 개인 노출 조건. 본인 숨김 댓글은 본인에게만 보인다. */
    static final String VISIBLE_COMMENT =
            "cm.deleted_at IS NULL AND (cm.status='visible' OR cm.user_id=CAST(:viewer AS uuid)) AND "
            + COMMENT_UNBLOCKED;
}

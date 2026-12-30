package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code community_post_videos}(V124) — 피드백 요청 글이 가리키는 내 연습 영상(community.feedback). {@code id} 는 글의 id 다.
 * 영상을 복사하지 않고 {@code video_id} 로 가리키며, 원본이 지워지면 DB 가 {@code video_id} 를 비운다.
 * {@code withdrawnAt} 이 있으면 글쓴이가 공개를 철회한 것이다.
 */
@Entity
@Table(name = "community_post_videos")
class CommunityPostVideoEntity extends AppGeneratedUuidEntity {

    @Column(updatable = false)
    public UUID videoId;

    @Column(nullable = false, updatable = false)
    public int durationMs;

    public Instant withdrawnAt;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    protected CommunityPostVideoEntity() {
    }

    public CommunityPostVideoEntity(UUID postId, UUID videoId, int durationMs) {
        super(postId);
        this.videoId = videoId;
        this.durationMs = durationMs;
    }

}

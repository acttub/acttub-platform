package com.acttub.actingapi.coaching.practice;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

/**
 * {@code practices}(V14) — 0.1.0 연습 회차. 같은 {@code root_id} 가 한 묶음이고 묶음 속성(제목·태그·즐겨찾기·숨김)은 첫 행에
 * 있다. 단계·닫힌 까닭·세션 목적은 DB 값 그대로 문자열이고 허용 값은 CHECK 가 지킨다. 회차를 화면에 싣는 조회는 영상·분석·대화·
 * 작업을 함께 보는 native 문장이다.
 */
@Entity
@Table(name = "practices")
class PracticeEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID userId;

    UUID videoId;

    @Column(nullable = false)
    UUID rootId;

    @Column(nullable = false)
    int ordinal;

    @Column(nullable = false)
    String stage;

    String closeReason;

    @Column(nullable = false)
    String experienceVersion;

    UUID requestId;

    // bpchar 이라 JdbcTypeCode 를 함께 준다(RefreshTokenEntity 와 같다).
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(columnDefinition = "char(64)")
    String requestFingerprint;

    @Column(nullable = false)
    String situation;

    @Column(nullable = false)
    String characterContext;

    @Column(nullable = false)
    String goal;

    @Column(nullable = false)
    String blockageKind;

    @Column(nullable = false)
    String subBranch;

    String blockageDetail;

    String title;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, insertable = false, columnDefinition = "jsonb")
    JsonNode tags;

    @Column(nullable = false)
    boolean favorite;

    Instant hiddenAt;

    Instant legacyHiddenAt;

    @Column(nullable = false, updatable = false)
    Instant createdAt;

    @Column(nullable = false)
    Instant updatedAt;

    String sessionPurpose;

    @Column(nullable = false)
    boolean faceMosaic;

    /** 영상 파일을 늦어도 이때 지운다(V135). 지우기를 고르지 않았거나 이미 지웠으면 비어 있다. */
    Instant videoPurgeAfter;

    UUID readingSessionId;

    String language;

    /** 옛 연습의 앞선 대화(V109). 옮길 때 한 번 채웠고 코드는 쓰지 않는다 — 읽기는 native 조회다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(insertable = false, updatable = false, columnDefinition = "jsonb")
    JsonNode previousConversations;

    protected PracticeEntity() {
    }

    /** 첫 회차(제 묶음의 뿌리). */
    public PracticeEntity(UUID id, UUID userId, String stage, String experienceVersion, String blockageKind, String subBranch,
            Instant now) {
        super(id);
        this.userId = userId;
        this.rootId = id;
        this.ordinal = 1;
        this.stage = stage;
        this.experienceVersion = experienceVersion;
        this.situation = "";
        this.characterContext = "";
        this.goal = "";
        this.blockageKind = blockageKind;
        this.subBranch = subBranch;
        this.createdAt = now;
        this.updatedAt = now;
    }
}

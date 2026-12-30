package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code script_cocreations}(V56) — 찍을 대사 같이 만들기의 생성 요청 하나 (SOMA-721).
 *
 * <p>(user_id, request_id) 가 유일하다. {@code versions} 가 비어 있으면 아직 만드는 중이다. 조건과 버전은 JSON 글을 text 칸에
 * 그대로 둔다(모양은 서비스가 정한다). {@code current_version} 이 -1 이면 실패한 시도다(하루 실패 수만 센다). {@code busy_since} 는 수정이 도는 중이라는 표시이고, 확정하면 {@code script_id} 가 찬다.
 */
@Entity
@Table(name = "script_cocreations")
class ScriptCocreationEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    private UUID userId;

    @Column(nullable = false)
    public UUID requestId;

    public String conditions;

    public String versions;

    @Column(nullable = false)
    public int currentVersion;

    @Column(nullable = false)
    public int revisionsUsed;

    public String model;

    public Instant busySince;

    public UUID scriptId;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    protected ScriptCocreationEntity() {
    }

    ScriptCocreationEntity(UUID id, UUID userId, UUID requestId) {
        super(id);
        this.userId = userId;
        this.requestId = requestId;
    }

}

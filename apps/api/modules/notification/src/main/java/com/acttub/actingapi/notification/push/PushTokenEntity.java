package com.acttub.actingapi.notification.push;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code push_tokens}의 런타임·스키마 검증 매핑.
 *
 * <p>ID는 앱이 아니라 DB default가 만든다. 신규 행은 Spring Data {@code save()}가 아니라 native upsert로 넣는다
 * (토글·활성 확인과 한 문장이라 native 로 남았다). 해제와 연습 알림 후보의 단말 읽기가 이 매핑을 쓴다.
 */
@Entity
@Table(name = "push_tokens")
class PushTokenEntity {

    @Id
    @Column(nullable = false, insertable = false, updatable = false)
    public UUID id;

    @Column(nullable = false)
    public UUID userId;

    @Column(nullable = false)
    public String token;

    @Column(nullable = false)
    public String platform;

    /** 이 단말이 쓰는 말. 알림 문구를 고를 때 읽는다 (SOMA-544). */
    @Column(nullable = false)
    public String locale;

    public String appVersion;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant updatedAt;

    protected PushTokenEntity() { }
}

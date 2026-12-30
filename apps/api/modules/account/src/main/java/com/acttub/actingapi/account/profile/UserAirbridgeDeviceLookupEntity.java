package com.acttub.actingapi.account.profile;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code user_airbridge_device_lookups}(V43, SOMA-643) — 앱이 넘긴 Airbridge 기기 ID 를 유입 출처를 다시 물을 때까지 두는 줄.
 * 계정마다 한 줄이고, 귀속을 받거나 24시간이 지나면 지운다. 기기 ID 는 이 표에만 있다.
 *
 * <p>보관과 재조회 문장은 {@link SignupAttributionRepository}에 있다.
 */
@Entity
@Table(name = "user_airbridge_device_lookups")
class UserAirbridgeDeviceLookupEntity {

    @Id
    @Column(nullable = false)
    private UUID userId;

    @Column(nullable = false)
    private String platform;

    @Column(nullable = false)
    private String deviceUuid;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private int attempts;

    @Column(nullable = false)
    private Instant nextAttemptAt;

}

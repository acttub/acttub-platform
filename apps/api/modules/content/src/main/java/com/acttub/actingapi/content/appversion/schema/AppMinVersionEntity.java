package com.acttub.actingapi.content.appversion.schema;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code app_min_versions}(V105) — 스토어를 보고 서버가 올리는 플랫폼별 최소 앱 판(SOMA-1150). 플랫폼(ios·android)마다 한 줄이고
 * 앱 코드는 JPQL 문장으로만 읽고 쓴다.
 */
@Entity
@Table(name = "app_min_versions")
public class AppMinVersionEntity {

    @Id
    @Column(name = "platform", nullable = false)
    private String platform;

    @Column(name = "minimum")
    private String minimum;

    @Column(name = "store_version")
    private String storeVersion;

    @Column(name = "store_live_since")
    private Instant storeLiveSince;

    @Column(name = "raised_at")
    private Instant raisedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AppMinVersionEntity() {
    }
}

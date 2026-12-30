package com.acttub.actingapi.content.ads;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** {@code ad_settings}(V78) — 빈도 상한 숫자 한 줄(id 1). 쓰기는 HQL {@code insert … on conflict (id) do update} 뿐이다. */
@Entity
@Table(name = "ad_settings")
class AdSettingsEntity {

    @Id
    @Column(nullable = false)
    private int id;

    @Column(nullable = false)
    public int windowMinutes;

    @Column(nullable = false)
    public int windowCap;

    @Column(nullable = false)
    public int firstDayCap;

    @Column(nullable = false)
    private Instant updatedAt;

    protected AdSettingsEntity() { }
}

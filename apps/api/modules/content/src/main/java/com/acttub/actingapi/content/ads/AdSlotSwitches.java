package com.acttub.actingapi.content.ads;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code ad_slot_switches} 를 읽는 문장(apps/api/CONTRACT.md §5-9). */
interface AdSlotSwitches extends Repository<AdSlotSwitchEntity, String> {

    @Query("select exists (select 1 from AdSlotSwitchEntity s where s.slotKey = :slot and not s.enabled)")
    boolean off(String slot);

    /** 전면 칸은 켠 행이 있어야 켜진다. 행이 없으면 두 조회 모두 false다. */
    @Query("select exists (select 1 from AdSlotSwitchEntity s where s.slotKey = :slot and s.enabled)")
    boolean switchedOn(String slot);
}

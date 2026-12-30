package com.acttub.actingapi.content.ads;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountFacts;
import com.acttub.actingapi.entitlement.entitlement.Entitlements;

/**
 * 광고 칸 고르기와 노출·클릭 기록(SOMA-876).
 * {@code ADS_ENABLED=false} 면 모든 칸이 NONE 이다(앱 빌드 없이 끄는 길). 연습 중 칸은 {@code ADS_PRACTICE_SLOT_PERCENT}
 * (기본 100)% 의 무료 사용자에게 켠다. 기본값이면 무료 사용자 전원이다. 칸 하나만 끄려면 {@code ad_slot_switches} 에서 그 칸을 enabled=false 로 둔다.
 * 전면 칸(SOMA-1085)은 거꾸로 enabled=true 줄을 넣어야 켜진다.
 * 한 사람에게 너무 자주 나가지 않게, 최근 windowMinutes 분 동안 내보낸 광고(HOUSE·NETWORK·DIRECT)가 상한 이상이면 NONE 이다
 * ({@link AdFrequency}). 가입 24시간 이내는 더 낮은 첫날 상한을 쓴다. NONE 은 세지 않는다.
 */
class AdService {
    private final AdRepository repository;
    private final Entitlements entitlements;
    private final Settings settings;
    private final AdSlotSwitches switches;
    private final AdFrequency frequency;
    private final AccountFacts accounts;
    private final Clock clock;

    AdService(AdRepository repository, Entitlements entitlements, Settings settings, AdSlotSwitches switches,
            AdFrequency frequency, AccountFacts accounts, Clock clock) {
        this.repository = repository;
        this.entitlements = entitlements;
        this.settings = settings;
        this.switches = switches;
        this.frequency = frequency;
        this.accounts = accounts;
        this.clock = clock;
    }

    static final Duration FIRST_DAY = Duration.ofHours(24);

    public record Settings(boolean enabled, int practiceSlotPercent) {
    }

    public enum Event { IMPRESSION, CLICK }

    public AdPicker.Pick pick(UUID userId, AdSlot slot) {
        if (!on(slot)) {
            return new AdPicker.Pick(AdPicker.Kind.NONE, slot, null);
        }
        boolean practiced = repository.practiced(userId);
        if (!practiced) {
            return new AdPicker.Pick(AdPicker.Kind.NONE, slot, null);
        }
        Instant now = clock.instant();
        if (overFrequency(userId, now)) {
            return new AdPicker.Pick(AdPicker.Kind.NONE, slot, null);
        }
        AdPicker.Viewer viewer = new AdPicker.Viewer(
                userId, true, entitlements.pro(userId), AdPicker.practiceOn(userId, settings.practiceSlotPercent()));
        AdPicker.Pick pick = AdPicker.pick(slot, viewer, repository.activeFor(slot.key(), now), today(now));
        if (pick.kind() != AdPicker.Kind.NONE) {
            frequency.recordServe(userId, now);
        }
        return pick;
    }

    /** 칸 하나와 지금 거기 나가는 것들. 꺼진 칸은 NONE 100% 하나다. */
    public record SlotShowing(AdSlot slot, List<AdPicker.Share> showing) {
    }

    /** 운영 화면용 — 모든 칸에 지금 무엇이 몇 % 로 나가는가. 고르기({@link #pick})와 같은 스위치·후보·규칙을 쓴다. */
    public List<SlotShowing> showing() {
        Instant now = clock.instant();
        return Arrays.stream(AdSlot.values())
                .map(slot -> new SlotShowing(slot, on(slot)
                        ? AdPicker.shares(slot, repository.activeFor(slot.key(), now), settings.practiceSlotPercent())
                        : List.of(new AdPicker.Share(AdPicker.Kind.NONE, null, 100))))
                .toList();
    }

    /** 전면 칸은 스위치 줄을 켜 둬야 나간다(SOMA-1085) — 운영에서 앱이 먼저 나가도 줄을 넣기 전까지는 NONE. */
    private boolean on(AdSlot slot) {
        return settings.enabled() && (slot.fullScreen() ? switches.switchedOn(slot.key()) : !switches.off(slot.key()));
    }

    private boolean overFrequency(UUID userId, Instant now) {
        AdFrequency.Limits limits = frequency.limits();
        boolean firstDay = accounts.signedUpAt(userId)
                .map(signedUp -> now.isBefore(signedUp.plus(FIRST_DAY)))
                .orElse(false);
        int cap = firstDay ? limits.firstDayCap() : limits.windowCap();
        return frequency.servedSince(userId, now.minus(Duration.ofMinutes(limits.windowMinutes()))) >= cap;
    }

    /** @return 광고가 없으면 false */
    public boolean record(UUID userId, UUID adId, AdSlot slot, Event event) {
        if (repository.find(adId).isEmpty()) {
            return false;
        }
        Instant now = clock.instant();
        if (event == Event.IMPRESSION) {
            repository.recordImpression(adId, userId, slot.key(), today(now), now);
        } else {
            repository.recordClick(adId, userId, slot.key(), today(now), now);
        }
        return true;
    }

    private static LocalDate today(Instant now) {
        return LocalDate.ofInstant(now, SEOUL);
    }
}

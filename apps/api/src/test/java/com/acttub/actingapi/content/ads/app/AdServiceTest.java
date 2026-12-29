package com.acttub.actingapi.content.ads.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.content.ads.domain.Ad;
import com.acttub.actingapi.content.ads.domain.AdDraft;
import com.acttub.actingapi.content.ads.domain.AdStats;
import com.acttub.actingapi.content.ads.domain.AdPicker;
import com.acttub.actingapi.content.ads.domain.AdSlot;
import com.acttub.actingapi.entitlement.entitlement.app.Entitlements;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AdServiceTest {
    // 한국 시각 10/27 00:30 — UTC 로는 아직 10/26 이다.
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-26T15:30:00Z"), ZoneOffset.UTC);
    private static final UUID USER = UUID.randomUUID();

    static final class FakeRepository implements AdRepository {
        boolean practiced = true;
        final List<Ad> ads = new ArrayList<>();
        final List<String> events = new ArrayList<>();

        @Override
        public List<Ad> activeFor(String slotKey, Instant now) {
            return ads.stream().filter(ad -> ad.slots().contains(slotKey)).toList();
        }

        @Override
        public Optional<Ad> find(UUID adId) {
            return ads.stream().filter(ad -> ad.id().equals(adId)).findFirst();
        }

        @Override
        public List<AdStats.Stored> all() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AdStats.Stored> findStored(UUID adId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public AdStats.Stored insert(AdDraft draft, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AdStats.Stored> update(UUID adId, AdDraft draft, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AdStats.Day> dailyEvents(UUID adId, LocalDate from, LocalDate to) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean practiced(UUID userId) {
            return practiced;
        }

        @Override
        public boolean recordImpression(UUID adId, UUID userId, String slotKey, LocalDate day, Instant now) {
            events.add("impression:" + slotKey + ":" + day);
            return true;
        }

        @Override
        public void recordClick(UUID adId, UUID userId, String slotKey, LocalDate day, Instant now) {
            events.add("click:" + slotKey + ":" + day);
        }
    }

    private static Ad direct() {
        return new Ad(UUID.randomUUID(), Ad.DIRECT, List.of("home_top"), "all", 0, "학원",
                null, null, null, "b.png", null, "https://example.com", null, 100, Set.of());
    }

    @Test
    @DisplayName("꺼 두면(ADS_ENABLED=false) 모두 NONE, 첫 연습 전도 NONE")
    void disabledAndFirstTime() {
        FakeRepository repo = new FakeRepository();
        repo.ads.add(direct());
        var off = new AdService(repo, Entitlements.NONE, new AdService.Settings(false, 50), AdSlotSwitches.ALWAYS_ON, AdFrequency.UNLIMITED, CLOCK);
        assertThat(off.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        repo.practiced = false;
        var on = new AdService(repo, Entitlements.NONE, new AdService.Settings(true, 50), AdSlotSwitches.ALWAYS_ON, AdFrequency.UNLIMITED, CLOCK);
        assertThat(on.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("서버에서 꺼 둔 칸만 NONE, 나머지 칸은 그대로 고른다")
    void slotSwitch() {
        FakeRepository repo = new FakeRepository();
        repo.ads.add(direct());
        AdSlotSwitches homeOff = slotKey -> "home_top".equals(slotKey);
        var service = new AdService(repo, Entitlements.NONE, new AdService.Settings(true, 100), homeOff, AdFrequency.UNLIMITED, CLOCK);
        assertThat(service.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        assertThat(service.pick(USER, AdSlot.SETTINGS_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(service.pick(USER, AdSlot.UPLOAD_WAIT).kind()).isEqualTo(AdPicker.Kind.NETWORK);
    }

    @Test
    @DisplayName("전면 칸은 스위치 줄을 enabled=true 로 넣어야 켜진다 — 줄이 없으면 꺼짐 (SOMA-1085)")
    void fullScreenSlotsAreOffUntilSwitchedOn() {
        FakeRepository repo = new FakeRepository();
        AdSlotSwitches none = new AdSlotSwitches() {
            @Override public boolean off(String slotKey) { return false; }
            @Override public boolean switchedOn(String slotKey) { return false; }
        };
        AdSlotSwitches onlyReading = new AdSlotSwitches() {
            @Override public boolean off(String slotKey) { return false; }
            @Override public boolean switchedOn(String slotKey) { return "reading_done_full".equals(slotKey); }
        };
        // 기본 구현은 「꺼 두지 않았으면 켜짐」이다 — 저장소 구현만 줄이 실제로 있는지 본다
        assertThat(AdSlotSwitches.ALWAYS_ON.switchedOn("reading_done_full")).isTrue();
        assertThat(((AdSlotSwitches) slotKey -> true).switchedOn("reading_done_full")).isFalse();
        var settings = new AdService.Settings(true, 100);
        assertThat(new AdService(repo, Entitlements.NONE, settings, none, AdFrequency.UNLIMITED, CLOCK).pick(USER, AdSlot.READING_DONE_FULL).kind())
                .isEqualTo(AdPicker.Kind.NONE);
        assertThat(new AdService(repo, Entitlements.NONE, settings, none, AdFrequency.UNLIMITED, CLOCK).pick(USER, AdSlot.ANALYZING_WAIT).kind())
                .isEqualTo(AdPicker.Kind.NETWORK);
        var service = new AdService(repo, Entitlements.NONE, settings, onlyReading, AdFrequency.UNLIMITED, CLOCK);
        assertThat(service.pick(USER, AdSlot.READING_DONE_FULL).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(service.pick(USER, AdSlot.SCRIPT_PARSE_FULL).kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("운영 화면용 목록은 모든 칸을 주고, 꺼 둔 칸과 광고를 모두 끈 서버는 NONE 100% 다")
    void showingListsEverySlot() {
        FakeRepository repo = new FakeRepository();
        repo.ads.add(direct());
        AdSlotSwitches settingsOff = slotKey -> "settings_top".equals(slotKey);
        var showing = new AdService(repo, Entitlements.NONE, new AdService.Settings(true, 100), settingsOff,
                AdFrequency.UNLIMITED, CLOCK).showing();
        assertThat(showing).extracting(AdService.SlotShowing::slot).containsExactly(AdSlot.values());
        for (var row : showing) {
            AdPicker.Kind expected = switch (row.slot()) {
                case HOME_TOP -> AdPicker.Kind.DIRECT;
                case SETTINGS_TOP -> AdPicker.Kind.NONE;
                default -> AdPicker.Kind.NETWORK;
            };
            assertThat(row.showing()).as(row.slot().key()).singleElement()
                    .satisfies(share -> assertThat(share.kind()).isEqualTo(expected))
                    .satisfies(share -> assertThat(share.percent()).isEqualTo(100));
        }
        assertThat(new AdService(repo, Entitlements.NONE, new AdService.Settings(false, 100), AdSlotSwitches.ALWAYS_ON,
                AdFrequency.UNLIMITED, CLOCK).showing())
                .allSatisfy(row -> assertThat(row.showing()).singleElement()
                        .extracting(AdPicker.Share::kind).isEqualTo(AdPicker.Kind.NONE));
    }

    @Test
    @DisplayName("Pro 판정을 결제 도메인에 묻고 Pro 면 어느 칸이든 NONE, 연습 중 칸 비율 0% 면 무료도 NONE, 100% 면 채운다")
    void proAndPercent() {
        FakeRepository repo = new FakeRepository();
        var pro = new AdService(repo, userId -> true, new AdService.Settings(true, 100), AdSlotSwitches.ALWAYS_ON, AdFrequency.UNLIMITED, CLOCK);
        assertThat(pro.pick(USER, AdSlot.UPLOAD_WAIT).kind()).isEqualTo(AdPicker.Kind.NONE);
        assertThat(pro.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        var none = new AdService(repo, Entitlements.NONE, new AdService.Settings(true, 0), AdSlotSwitches.ALWAYS_ON, AdFrequency.UNLIMITED, CLOCK);
        assertThat(none.pick(USER, AdSlot.UPLOAD_WAIT).kind()).isEqualTo(AdPicker.Kind.NONE);
        var all = new AdService(repo, Entitlements.NONE, new AdService.Settings(true, 100), AdSlotSwitches.ALWAYS_ON, AdFrequency.UNLIMITED, CLOCK);
        assertThat(all.pick(USER, AdSlot.UPLOAD_WAIT).kind()).isEqualTo(AdPicker.Kind.NETWORK);
    }

    static final class FakeFrequency implements AdFrequency {
        Limits limits = new Limits(10, 5, 3);
        Instant signedUp = Instant.parse("2026-01-01T00:00:00Z");
        final List<Instant> serves = new ArrayList<>();

        @Override
        public Limits limits() {
            return limits;
        }

        @Override
        public Limits update(Limits next, Instant now) {
            limits = next;
            return next;
        }

        @Override
        public int servedSince(UUID userId, Instant since) {
            return (int) serves.stream().filter(at -> at.isAfter(since)).count();
        }

        @Override
        public Optional<Instant> signedUpAt(UUID userId) {
            return Optional.ofNullable(signedUp);
        }

        @Override
        public void recordServe(UUID userId, Instant at) {
            serves.add(at);
        }

        @Override
        public int purgeBefore(Instant before) {
            return 0;
        }
    }

    private static AdService limited(FakeRepository repo, FakeFrequency frequency, Clock clock) {
        return new AdService(repo, Entitlements.NONE, new AdService.Settings(true, 100),
                AdSlotSwitches.ALWAYS_ON, frequency, clock);
    }

    @Test
    @DisplayName("10분에 5개를 내보냈으면 그 뒤는 NONE, 창이 지나면 다시 나온다")
    void windowCap() {
        FakeRepository repo = new FakeRepository();
        FakeFrequency frequency = new FakeFrequency();
        for (int i = 0; i < 5; i++) {
            assertThat(limited(repo, frequency, CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        }
        assertThat(limited(repo, frequency, CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        assertThat(frequency.serves).hasSize(5);
        Clock later = Clock.fixed(CLOCK.instant().plusSeconds(10 * 60 + 1), ZoneOffset.UTC);
        assertThat(limited(repo, frequency, later).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
    }

    @Test
    @DisplayName("직접·자체 광고도 센다, NONE 은 세지 않는다")
    void countsEveryKindButNone() {
        FakeRepository repo = new FakeRepository();
        repo.ads.add(direct());
        FakeFrequency frequency = new FakeFrequency();
        var service = limited(repo, frequency, CLOCK);
        assertThat(service.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.DIRECT);
        assertThat(frequency.serves).hasSize(1);
        repo.practiced = false;
        for (int i = 0; i < 10; i++) {
            assertThat(service.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        }
        assertThat(frequency.serves).hasSize(1);
        repo.practiced = true;
        for (int i = 0; i < 4; i++) {
            service.pick(USER, AdSlot.HOME_TOP);
        }
        assertThat(frequency.serves).hasSize(5);
        assertThat(service.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("가입 24시간 이내는 첫날 상한(3개), 24시간이 지나면 보통 상한")
    void firstDayCap() {
        FakeRepository repo = new FakeRepository();
        FakeFrequency frequency = new FakeFrequency();
        frequency.signedUp = CLOCK.instant().minusSeconds(23 * 3600);
        for (int i = 0; i < 3; i++) {
            assertThat(limited(repo, frequency, CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        }
        assertThat(limited(repo, frequency, CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        frequency.serves.clear();
        frequency.signedUp = CLOCK.instant().minusSeconds(25 * 3600);
        for (int i = 0; i < 5; i++) {
            assertThat(limited(repo, frequency, CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        }
        assertThat(limited(repo, frequency, CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("상한을 0 으로 두면 늘 NONE, 설정을 바꾸면 바로 따른다")
    void settingsApply() {
        FakeRepository repo = new FakeRepository();
        FakeFrequency frequency = new FakeFrequency();
        frequency.limits = new AdFrequency.Limits(10, 0, 0);
        assertThat(limited(repo, frequency, CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        frequency.limits = new AdFrequency.Limits(10, 1, 1);
        assertThat(limited(repo, frequency, CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(limited(repo, frequency, CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("기록은 한국 날짜로 남고, 없는 광고면 false")
    void recordUsesSeoulDay() {
        FakeRepository repo = new FakeRepository();
        Ad ad = direct();
        repo.ads.add(ad);
        var service = new AdService(repo, Entitlements.NONE, new AdService.Settings(true, 50), AdSlotSwitches.ALWAYS_ON, AdFrequency.UNLIMITED, CLOCK);
        assertThat(service.record(USER, ad.id(), AdSlot.HOME_TOP, AdService.Event.IMPRESSION)).isTrue();
        assertThat(service.record(USER, ad.id(), AdSlot.HOME_TOP, AdService.Event.CLICK)).isTrue();
        assertThat(service.record(USER, UUID.randomUUID(), AdSlot.HOME_TOP, AdService.Event.CLICK)).isFalse();
        assertThat(repo.events).containsExactly("impression:home_top:2026-10-27", "click:home_top:2026-10-27");
    }
}

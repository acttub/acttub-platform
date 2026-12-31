package com.acttub.actingapi.content.ads;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountFacts;
import com.acttub.actingapi.entitlement.entitlement.Entitlements;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AdServiceTest {
    // 한국 시각 10/27 00:30 — UTC 로는 아직 10/26 이다.
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-26T15:30:00Z"), ZoneOffset.UTC);
    private static final UUID USER = UUID.randomUUID();

    private final AdRepository repo = mock(AdRepository.class);
    private final AdFrequency frequency = mock(AdFrequency.class);
    private final AccountFacts accounts = mock(AccountFacts.class);
    private final AdSlotSwitches switches = mock(AdSlotSwitches.class);
    private final List<Instant> serves = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(repo.practiced(USER)).thenReturn(true);
        when(switches.switchedOn(any())).thenReturn(true);
        when(frequency.limits()).thenReturn(new AdFrequency.Limits(10, 5, 3));
        when(accounts.signedUpAt(USER)).thenReturn(Optional.of(Instant.parse("2026-01-01T00:00:00Z")));
        when(frequency.servedSince(eq(USER), any())).thenAnswer(call ->
                (int) serves.stream().filter(at -> at.isAfter(call.getArgument(1))).count());
        doAnswer(call -> serves.add(call.getArgument(1))).when(frequency).recordServe(eq(USER), any());
    }

    private AdService service(boolean enabled, int percent, Entitlements entitlements) {
        return new AdService(repo, entitlements, new AdService.Settings(enabled, percent),
                switches, frequency, accounts, CLOCK);
    }

    private static Ad direct() {
        return new Ad(UUID.randomUUID(), Ad.DIRECT, List.of("home_top"), "all", 0, "학원",
                null, null, null, "b.png", null, "https://example.com", null, 100, Set.of());
    }

    @Test
    @DisplayName("꺼 두면(ADS_ENABLED=false) 모두 NONE, 첫 연습 전도 NONE")
    void disabledAndFirstTime() {
        when(repo.activeFor("home_top", CLOCK.instant())).thenReturn(List.of(direct()));
        var off = service(false, 50, Entitlements.NONE);
        assertThat(off.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        when(repo.practiced(USER)).thenReturn(false);
        var on = service(true, 50, Entitlements.NONE);
        assertThat(on.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("서버에서 꺼 둔 칸만 NONE, 나머지 칸은 그대로 고른다")
    void slotSwitch() {
        when(repo.activeFor("home_top", CLOCK.instant())).thenReturn(List.of(direct()));
        when(switches.off("home_top")).thenReturn(true);
        var service = service(true, 100, Entitlements.NONE);
        assertThat(service.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        assertThat(service.pick(USER, AdSlot.SETTINGS_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(service.pick(USER, AdSlot.UPLOAD_WAIT).kind()).isEqualTo(AdPicker.Kind.NETWORK);
    }

    @Test
    @DisplayName("전면 칸은 스위치 줄을 enabled=true 로 넣어야 켜진다 — 줄이 없으면 꺼짐 (SOMA-1085)")
    void fullScreenSlotsAreOffUntilSwitchedOn() {
        when(switches.switchedOn(any())).thenReturn(false);
        var service = service(true, 100, Entitlements.NONE);
        assertThat(service.pick(USER, AdSlot.READING_DONE_FULL).kind()).isEqualTo(AdPicker.Kind.NONE);
        assertThat(service.pick(USER, AdSlot.ANALYZING_WAIT).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        when(switches.switchedOn("reading_done_full")).thenReturn(true);
        assertThat(service.pick(USER, AdSlot.READING_DONE_FULL).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(service.pick(USER, AdSlot.SCRIPT_PARSE_FULL).kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("운영 화면용 목록은 모든 칸을 주고, 꺼 둔 칸과 광고를 모두 끈 서버는 NONE 100% 다")
    void showingListsEverySlot() {
        when(repo.activeFor("home_top", CLOCK.instant())).thenReturn(List.of(direct()));
        when(switches.off("settings_top")).thenReturn(true);
        var showing = service(true, 100, Entitlements.NONE).showing();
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
        assertThat(service(false, 100, Entitlements.NONE).showing())
                .allSatisfy(row -> assertThat(row.showing()).singleElement()
                        .extracting(AdPicker.Share::kind).isEqualTo(AdPicker.Kind.NONE));
    }

    @Test
    @DisplayName("Pro 판정을 결제 도메인에 묻고 Pro 면 어느 칸이든 NONE, 연습 중 칸 비율 0% 면 무료도 NONE, 100% 면 채운다")
    void proAndPercent() {
        var pro = service(true, 100, userId -> true);
        assertThat(pro.pick(USER, AdSlot.UPLOAD_WAIT).kind()).isEqualTo(AdPicker.Kind.NONE);
        assertThat(pro.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        var none = service(true, 0, Entitlements.NONE);
        assertThat(none.pick(USER, AdSlot.UPLOAD_WAIT).kind()).isEqualTo(AdPicker.Kind.NONE);
        var all = service(true, 100, Entitlements.NONE);
        assertThat(all.pick(USER, AdSlot.UPLOAD_WAIT).kind()).isEqualTo(AdPicker.Kind.NETWORK);
    }

    private AdService limited(Clock clock) {
        return new AdService(repo, Entitlements.NONE, new AdService.Settings(true, 100),
                switches, frequency, accounts, clock);
    }

    @Test
    @DisplayName("10분에 5개를 내보냈으면 그 뒤는 NONE, 창이 지나면 다시 나온다")
    void windowCap() {
        for (int i = 0; i < 5; i++) {
            assertThat(limited(CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        }
        assertThat(limited(CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        assertThat(serves).hasSize(5);
        Clock later = Clock.fixed(CLOCK.instant().plusSeconds(10 * 60 + 1), ZoneOffset.UTC);
        assertThat(limited(later).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
    }

    @Test
    @DisplayName("직접·자체 광고도 센다, NONE 은 세지 않는다")
    void countsEveryKindButNone() {
        when(repo.activeFor("home_top", CLOCK.instant())).thenReturn(List.of(direct()));
        var service = limited(CLOCK);
        assertThat(service.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.DIRECT);
        assertThat(serves).hasSize(1);
        when(repo.practiced(USER)).thenReturn(false);
        for (int i = 0; i < 10; i++) {
            assertThat(service.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        }
        assertThat(serves).hasSize(1);
        when(repo.practiced(USER)).thenReturn(true);
        for (int i = 0; i < 4; i++) {
            service.pick(USER, AdSlot.HOME_TOP);
        }
        assertThat(serves).hasSize(5);
        assertThat(service.pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("가입 24시간 이내는 첫날 상한(3개), 24시간이 지나면 보통 상한")
    void firstDayCap() {
        when(accounts.signedUpAt(USER)).thenReturn(Optional.of(CLOCK.instant().minusSeconds(23 * 3600)));
        for (int i = 0; i < 3; i++) {
            assertThat(limited(CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        }
        assertThat(limited(CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        serves.clear();
        when(accounts.signedUpAt(USER)).thenReturn(Optional.of(CLOCK.instant().minusSeconds(25 * 3600)));
        for (int i = 0; i < 5; i++) {
            assertThat(limited(CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        }
        assertThat(limited(CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("상한을 0 으로 두면 늘 NONE, 설정을 바꾸면 바로 따른다")
    void settingsApply() {
        when(frequency.limits()).thenReturn(new AdFrequency.Limits(10, 0, 0));
        assertThat(limited(CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
        when(frequency.limits()).thenReturn(new AdFrequency.Limits(10, 1, 1));
        assertThat(limited(CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(limited(CLOCK).pick(USER, AdSlot.HOME_TOP).kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("기록은 한국 날짜로 남고, 없는 광고면 false")
    void recordUsesSeoulDay() {
        Ad ad = direct();
        when(repo.find(ad.id())).thenReturn(Optional.of(ad));
        var service = service(true, 50, Entitlements.NONE);
        assertThat(service.record(USER, ad.id(), AdSlot.HOME_TOP, AdService.Event.IMPRESSION)).isTrue();
        assertThat(service.record(USER, ad.id(), AdSlot.HOME_TOP, AdService.Event.CLICK)).isTrue();
        assertThat(service.record(USER, UUID.randomUUID(), AdSlot.HOME_TOP, AdService.Event.CLICK)).isFalse();
        var recorded = inOrder(repo);
        LocalDate day = LocalDate.of(2026, 10, 27);
        recorded.verify(repo).recordImpression(ad.id(), USER, "home_top", day, CLOCK.instant());
        recorded.verify(repo).recordClick(ad.id(), USER, "home_top", day, CLOCK.instant());
        verify(repo).recordImpression(any(), any(), any(), any(), any());
        verify(repo).recordClick(any(), any(), any(), any(), any());
    }
}

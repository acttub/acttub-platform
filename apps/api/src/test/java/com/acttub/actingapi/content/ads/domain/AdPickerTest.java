package com.acttub.actingapi.content.ads.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AdPickerTest {
    private static final LocalDate DAY = LocalDate.of(2026, 10, 26);
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static Ad direct(String slot, String large, String banner, int priority) {
        return direct(slot, large, banner, priority, 100);
    }

    private static Ad direct(String slot, String large, String banner, int priority, int share) {
        return new Ad(UUID.randomUUID(), Ad.DIRECT, List.of(slot), "all", priority, "학원",
                null, null, large, banner, null, "https://example.com", null, share, Set.of());
    }

    private static Ad excluding(Ad ad, UUID... userIds) {
        return new Ad(ad.id(), ad.kind(), ad.slots(), ad.audience(), ad.priority(), ad.advertiserName(), ad.headline(),
                ad.body(), ad.imageLargeBanner(), ad.imageBanner(), ad.imageMediumRectangle(), ad.linkUrl(), ad.appPath(),
                ad.sharePercent(), Set.of(userIds));
    }

    private static Ad house(String slot, String audience, String headline, String path) {
        return house(slot, audience, headline, path, 100);
    }

    private static Ad house(String slot, String audience, String headline, String path, int share) {
        return new Ad(UUID.randomUUID(), Ad.HOUSE, List.of(slot), audience, 0, null,
                headline, null, null, null, null, null, path, share, Set.of());
    }

    private static AdPicker.Viewer viewer(boolean practiced, boolean pro, boolean practiceOn) {
        return new AdPicker.Viewer(USER, practiced, pro, practiceOn);
    }

    @Test
    @DisplayName("전면 칸은 학원·우리 앱 광고가 있어도 AdMob 만 — 첫 연습 전·Pro 는 NONE (SOMA-1085)")
    void fullScreenSlotsAreAdMobOnly() {
        List<Ad> both = List.of(direct("analyzing_wait_full", "l.png", "b.png", 9), house("analyzing_wait_full", "all", "Pro", "/pro"));
        var free = AdPicker.pick(AdSlot.ANALYZING_WAIT_FULL, viewer(true, false, true), both, DAY);
        assertThat(free.kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(free.ad()).isNull();
        assertThat(free.fallback()).isNull();
        assertThat(AdPicker.pick(AdSlot.SCRIPT_PARSE_FULL, viewer(false, false, true), both, DAY).kind()).isEqualTo(AdPicker.Kind.NONE);
        // 연습 중 배너 A/B 에서 끈 사람도 전면 칸은 받는다 — 전면 칸은 칸 스위치로만 켜고 끈다
        assertThat(AdPicker.pick(AdSlot.SCRIPT_PARSE_FULL, viewer(true, false, false), both, DAY).kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(AdPicker.pick(AdSlot.READING_DONE_FULL, viewer(true, true, true), both, DAY).kind()).isEqualTo(AdPicker.Kind.NONE);
        assertThat(AdSlot.of("reading_done_full")).contains(AdSlot.READING_DONE_FULL);
        assertThat(AdSlot.READING_DONE_FULL.fullScreen()).isTrue();
        assertThat(AdSlot.of("coaching_done_full")).contains(AdSlot.COACHING_DONE_FULL);
        assertThat(AdSlot.COACHING_DONE_FULL.fullScreen()).isTrue();
        assertThat(AdSlot.ANALYZING_WAIT.fullScreen()).isFalse();
    }

    @Test
    @DisplayName("첫 연습 전이면 어떤 칸이든 NONE")
    void noneBeforeFirstPractice() {
        var pick = AdPicker.pick(AdSlot.HOME_TOP, viewer(false, false, true),
                List.of(direct("home_top", null, "b.png", 0)), DAY);
        assertThat(pick.kind()).isEqualTo(AdPicker.Kind.NONE);
    }

    @Test
    @DisplayName("직접 광고가 자체 광고보다 먼저고, 칸 규격 이미지가 없는 직접 광고는 건너뛴다")
    void directBeforeHouseAndNeedsSizedImage() {
        Ad wrongSize = direct("home_top", "large.png", null, 9);
        Ad fits = direct("home_top", null, "banner.png", 0);
        Ad ours = house("home_top", "all", "이번 주 챌린지", "/challenges");
        var pick = AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false), List.of(wrongSize, ours, fits), DAY);
        assertThat(pick.kind()).isEqualTo(AdPicker.Kind.DIRECT);
        assertThat(pick.ad()).isEqualTo(fits);

        var housePick = AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false), List.of(wrongSize, ours), DAY);
        assertThat(housePick.kind()).isEqualTo(AdPicker.Kind.HOUSE);
        assertThat(housePick.ad()).isEqualTo(ours);
    }

    @Test
    @DisplayName("Pro 는 어느 칸이든 광고가 없다 — 학원 직접 광고·우리 앱 광고·AdMob 모두")
    void proSeesNoAds() {
        Ad upsell = house("profile_top", "free", "Pro 로 더 연습하기", "/pro");
        Ad forPro = house("profile_top", "pro", "이번 주 챌린지", "/challenges");
        Ad academy = direct("profile_top", null, "b.png", 0);
        for (List<Ad> candidates : List.of(List.<Ad>of(), List.of(upsell), List.of(forPro), List.of(academy))) {
            assertThat(AdPicker.pick(AdSlot.PROFILE_TOP, viewer(true, true, false), candidates, DAY, () -> 0).kind())
                    .isEqualTo(AdPicker.Kind.NONE);
        }
        var free = AdPicker.pick(AdSlot.PROFILE_TOP, viewer(true, false, false), List.of(upsell), DAY);
        assertThat(free.kind()).isEqualTo(AdPicker.Kind.HOUSE);
    }

    @Test
    @DisplayName("연습 중 칸은 Pro 면 NONE, 무료라도 A/B 꺼진 쪽이면 NONE, 켠 쪽이면 채운다")
    void practiceSlots() {
        assertThat(AdPicker.pick(AdSlot.ANALYZING_WAIT, viewer(true, true, true), List.of(), DAY).kind())
                .isEqualTo(AdPicker.Kind.NONE);
        assertThat(AdPicker.pick(AdSlot.ANALYZING_WAIT, viewer(true, false, false), List.of(), DAY).kind())
                .isEqualTo(AdPicker.Kind.NONE);
        assertThat(AdPicker.pick(AdSlot.ANALYZING_WAIT, viewer(true, false, true), List.of(), DAY).kind())
                .isEqualTo(AdPicker.Kind.NETWORK);
    }

    @Test
    @DisplayName("보이지 않을 계정에 든 사람에게는 그 직접 광고가 없는 것처럼 우리 앱 광고 → AdMob 으로 넘어간다. 다른 사람은 그대로 받는다 (SOMA-1069)")
    void excludedViewerSkipsDirectAd() {
        Ad play = excluding(direct("home_top", null, "b.png", 9), USER);
        Ad ours = house("home_top", "all", "이번 주 챌린지", "/challenges");

        var toTeam = AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false), List.of(play, ours), DAY, () -> 0);
        assertThat(toTeam.kind()).isEqualTo(AdPicker.Kind.HOUSE);
        assertThat(toTeam.ad()).isEqualTo(ours);
        assertThat(AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false), List.of(play), DAY, () -> 0).kind())
                .isEqualTo(AdPicker.Kind.NETWORK);

        var toOthers = AdPicker.pick(AdSlot.HOME_TOP, new AdPicker.Viewer(UUID.randomUUID(), true, false, false),
                List.of(play, ours), DAY, () -> 0);
        assertThat(toOthers.kind()).isEqualTo(AdPicker.Kind.DIRECT);
        assertThat(toOthers.ad()).isEqualTo(play);
    }

    @Test
    @DisplayName("우리 앱 광고도 보이지 않을 계정에 든 사람에게는 고르지 않고 fallback 으로도 주지 않는다 (SOMA-1069)")
    void excludedViewerSkipsHouseAd() {
        Ad hidden = excluding(house("home_top", "all", "이번 주 챌린지", "/challenges", 50), USER);
        var pick = AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false), List.of(hidden), DAY, () -> 0);
        assertThat(pick.kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(pick.fallback()).isNull();
        assertThat(AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false), List.of(hidden), DAY, () -> 99).fallback())
                .isNull();

        Ad other = house("home_top", "all", "Pro 로 더 연습하기", "/pro");
        var next = AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false), List.of(hidden, other), DAY, () -> 0);
        assertThat(next.kind()).isEqualTo(AdPicker.Kind.HOUSE);
        assertThat(next.ad()).isEqualTo(other);
    }

    @Test
    @DisplayName("excludes 는 목록에 든 id 만 참이고, 사람을 모르면(null) 거짓이다")
    void excludesNullSafe() {
        Ad ad = excluding(direct("home_top", null, "b.png", 0), USER);
        assertThat(ad.excludes(USER)).isTrue();
        assertThat(ad.excludes(UUID.randomUUID())).isFalse();
        assertThat(ad.excludes(null)).isFalse();
        assertThat(direct("home_top", null, "b.png", 0).excludedUserIds()).isEmpty();
    }

    @Test
    @DisplayName("다른 칸 광고와 앱 안 경로가 없는 자체 광고는 고르지 않는다")
    void targetsAndPath() {
        var pick = AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false),
                List.of(direct("profile_top", null, "b.png", 0), house("home_top", "all", "문구", "https://x")), DAY);
        assertThat(pick.kind()).isEqualTo(AdPicker.Kind.NETWORK);
    }

    @Test
    @DisplayName("우리 앱 광고는 비율 확률로만 나가고 아니면 AdMob 이다: 0% 는 늘 NETWORK, 100% 는 늘 HOUSE, 50% 는 난수 49 까지 HOUSE")
    void houseShare() {
        var viewer = viewer(true, false, false);
        for (int roll = 0; roll < 100; roll++) {
            int r = roll;
            assertThat(AdPicker.pick(AdSlot.HOME_TOP, viewer, List.of(house("home_top", "all", "문구", "/pro", 0)), DAY, () -> r)
                    .kind()).isEqualTo(AdPicker.Kind.NETWORK);
            var full = AdPicker.pick(AdSlot.HOME_TOP, viewer, List.of(house("home_top", "all", "문구", "/pro", 100)), DAY, () -> r);
            assertThat(full.kind()).isEqualTo(AdPicker.Kind.HOUSE);
            assertThat(full.ad()).isNotNull();
        }
        List<Ad> half = List.of(house("home_top", "all", "문구", "/pro", 50));
        assertThat(AdPicker.pick(AdSlot.HOME_TOP, viewer, half, DAY, () -> 49).kind()).isEqualTo(AdPicker.Kind.HOUSE);
        var edge = AdPicker.pick(AdSlot.HOME_TOP, viewer, half, DAY, () -> 50);
        assertThat(edge.kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(edge.ad()).isNull();
        assertThat(edge.fallback()).isEqualTo(half.get(0));
        assertThat(AdPicker.pick(AdSlot.HOME_TOP, viewer, half, DAY, () -> 49).fallback()).isNull();
    }

    @Test
    @DisplayName("AdMob 대신 그릴 fallback: 비율에서 진 우리 앱 광고만, 0% 광고·우리 광고 없는 칸·대상 안 맞음·직접 광고 칸은 없다")
    void networkFallback() {
        var free = viewer(true, false, false);
        assertThat(AdPicker.pick(AdSlot.HOME_TOP, free, List.of(house("home_top", "all", "문구", "/pro", 0)), DAY, () -> 99)
                .fallback()).isNull();
        var empty = AdPicker.pick(AdSlot.HOME_TOP, free, List.of(), DAY, () -> 0);
        assertThat(empty.kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(empty.fallback()).isNull();
        assertThat(AdPicker.pick(AdSlot.HOME_TOP, free, List.of(house("home_top", "pro", "문구", "/pro", 50)), DAY, () -> 99)
                .fallback()).isNull();
        assertThat(AdPicker.pick(AdSlot.HOME_TOP, free, List.of(direct("home_top", null, "b.png", 0),
                house("home_top", "all", "문구", "/pro", 50)), DAY, () -> 99).fallback()).isNull();
    }

    @Test
    @DisplayName("직접 광고가 100% 면 늘 먼저 나가고 난수도 쓰지 않는다")
    void fullDirectNeverRolls() {
        var pick = AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false),
                List.of(direct("home_top", null, "b.png", 0), house("home_top", "all", "문구", "/pro", 0)), DAY,
                () -> { throw new AssertionError("direct must not roll"); });
        assertThat(pick.kind()).isEqualTo(AdPicker.Kind.DIRECT);
    }

    @Test
    @DisplayName("직접 20 · 우리 앱 30 이면 난수 0~19 직접, 20~49 우리 앱, 50~99 AdMob 이다")
    void directShareStacksBeforeHouse() {
        var viewer = viewer(true, false, false);
        List<Ad> ads = List.of(direct("home_top", null, "b.png", 0, 20), house("home_top", "all", "문구", "/pro", 30));
        int directs = 0;
        int houses = 0;
        int networks = 0;
        for (int roll = 0; roll < 100; roll++) {
            int r = roll;
            var kind = AdPicker.pick(AdSlot.HOME_TOP, viewer, ads, DAY, () -> r).kind();
            if (kind == AdPicker.Kind.DIRECT) {
                directs++;
                assertThat(r).isLessThan(20);
            } else if (kind == AdPicker.Kind.HOUSE) {
                houses++;
                assertThat(r).isBetween(20, 49);
            } else {
                networks++;
                assertThat(kind).isEqualTo(AdPicker.Kind.NETWORK);
                assertThat(r).isGreaterThanOrEqualTo(50);
            }
        }
        assertThat(List.of(directs, houses, networks)).containsExactly(20, 30, 50);
    }

    @Test
    @DisplayName("직접 광고가 비율에서 지고 우리 앱 광고가 없으면 AdMob 이다")
    void directShareFallsToNetwork() {
        var pick = AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false),
                List.of(direct("home_top", null, "b.png", 0, 20)), DAY, () -> 20);
        assertThat(pick.kind()).isEqualTo(AdPicker.Kind.NETWORK);
        assertThat(pick.ad()).isNull();
        assertThat(AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false),
                List.of(direct("home_top", null, "b.png", 0, 20)), DAY, () -> 19).kind()).isEqualTo(AdPicker.Kind.DIRECT);
    }

    @Test
    @DisplayName("A/B 배정은 같은 사람에게 늘 같고, 0%·100% 는 끝값이며 50% 는 대략 절반이다")
    void practiceBucket() {
        assertThat(AdPicker.practiceOn(USER, 50)).isEqualTo(AdPicker.practiceOn(USER, 50));
        assertThat(AdPicker.practiceOn(USER, 0)).isFalse();
        assertThat(AdPicker.practiceOn(USER, 100)).isTrue();
        assertThat(AdPicker.practiceOn(USER, 150)).isTrue();
        long on = IntStream.range(0, 2000).filter(i -> AdPicker.practiceOn(UUID.randomUUID(), 50)).count();
        assertThat(on).isBetween(850L, 1150L);
    }

    @Test
    @DisplayName("같은 우선순위 후보는 사람·날마다 하나로 고정해 돌리고, 더 큰 우선순위가 이긴다")
    void rotationIsStable() {
        Ad a = direct("home_top", null, "a.png", 0);
        Ad b = direct("home_top", null, "b.png", 0);
        Ad top = direct("home_top", null, "t.png", 5);
        var first = AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false), List.of(a, b), DAY).ad();
        assertThat(AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false), List.of(b, a), DAY).ad()).isEqualTo(first);
        assertThat(AdPicker.pick(AdSlot.HOME_TOP, viewer(true, false, false), List.of(a, b, top), DAY).ad()).isEqualTo(top);
    }

    @Test
    @DisplayName("칸 키는 겹치지 않고 규격이 정해져 있다")
    void slotKeys() {
        assertThat(AdSlot.values()).extracting(AdSlot::key).doesNotHaveDuplicates();
        assertThat(AdSlot.of("analyzing_wait")).contains(AdSlot.ANALYZING_WAIT);
        assertThat(AdSlot.ANALYZING_WAIT.size()).isEqualTo(AdSize.MEDIUM_RECTANGLE);
        assertThat(AdSlot.of("nope")).isEmpty();
    }

    private static List<String> shares(AdSlot slot, int practicePercent, Ad... ads) {
        return AdPicker.shares(slot, List.of(ads), practicePercent).stream()
                .map(share -> share.kind() + (share.ad() == null ? "" : ":" + (share.ad().headline() == null ? "학원" : share.ad().headline()))
                        + " " + share.percent()).toList();
    }

    @Test
    @DisplayName("칸의 몫: 직접 광고, 남은 만큼의 우리 앱 광고, 나머지 AdMob 순이고 나갈 수 없는 광고는 세지 않는다")
    void sharesFollowThePickingRules() {
        assertThat(shares(AdSlot.HOME_TOP, 100)).containsExactly("NETWORK 100.0");
        assertThat(shares(AdSlot.HOME_TOP, 100, direct("home_top", null, "b.png", 0, 20), house("home_top", "all", "초대", "/x", 30)))
                .containsExactly("DIRECT:학원 20.0", "HOUSE:초대 30.0", "NETWORK 50.0");
        assertThat(shares(AdSlot.HOME_TOP, 100, direct("home_top", null, "b.png", 0, 80), house("home_top", "all", "초대", "/x", 50)))
                .as("우리 앱 광고는 직접 광고가 남긴 만큼만").containsExactly("DIRECT:학원 80.0", "HOUSE:초대 20.0");
        assertThat(shares(AdSlot.HOME_TOP, 100, house("home_top", "all", "초대", "/x", 50), house("home_top", "free", "Pro", "/pro", 100)))
                .containsExactlyInAnyOrder("HOUSE:초대 25.0", "HOUSE:Pro 50.0", "NETWORK 25.0");
        assertThat(shares(AdSlot.HOME_TOP, 100, house("home_top", "pro", "Pro 전용", "/x"), house("home_top", "all", "경로 없음", null),
                direct("home_top", "large.png", null, 0), direct("profile_top", null, "b.png", 0), house("home_top", "all", "0%", "/x", 0)))
                .containsExactly("NETWORK 100.0");
        assertThat(shares(AdSlot.HOME_TOP, 100, direct("home_top", null, "b.png", 1, 10), direct("home_top", null, "b.png", 9, 60)))
                .as("우선순위가 큰 것만 나간다").containsExactly("DIRECT:학원 60.0", "NETWORK 40.0");
    }

    @Test
    @DisplayName("칸의 몫: 연습 중 칸은 켠 사람만큼만 나가고, 전면 칸은 AdMob 뿐이다")
    void sharesOfPracticeAndFullScreenSlots() {
        Ad ours = house("upload_wait", "all", "초대", "/x", 50);
        assertThat(shares(AdSlot.UPLOAD_WAIT, 40, ours)).containsExactly("HOUSE:초대 20.0", "NETWORK 20.0", "NONE 60.0");
        assertThat(shares(AdSlot.UPLOAD_WAIT, 0, ours)).containsExactly("NONE 100.0");
        assertThat(shares(AdSlot.READING_DONE_FULL, 0, house("reading_done_full", "all", "초대", "/x"))).containsExactly("NETWORK 100.0");
    }

    @Test
    @DisplayName("칸의 몫은 실제로 고른 결과의 비율과 같다")
    void sharesMatchWhatPickActuallyServes() {
        List<Ad> ads = List.of(direct("home_top", null, "b.png", 3, 30), direct("home_top", null, "b.png", 3, 70),
                house("home_top", "all", "초대", "/x", 50), house("home_top", "all", "Pro", "/pro", 20));
        Map<String, Integer> served = new HashMap<>();
        int people = 2000;
        for (int person = 0; person < people; person++) {
            var viewer = new AdPicker.Viewer(new UUID(7, person), true, false, false);
            for (int roll = 0; roll < 100; roll++) {
                int drawn = roll;
                var pick = AdPicker.pick(AdSlot.HOME_TOP, viewer, ads, DAY, () -> drawn);
                served.merge(pick.kind() + (pick.ad() == null ? "" : ":" + pick.ad().id()), 1, Integer::sum);
            }
        }
        var shares = AdPicker.shares(AdSlot.HOME_TOP, ads, 100);
        assertThat(shares).hasSize(5);
        for (var share : shares) {
            String key = share.kind() + (share.ad() == null ? "" : ":" + share.ad().id());
            assertThat(served.get(key) / (double) people).as(key).isCloseTo(share.percent(), within(3.0));
        }
    }
}

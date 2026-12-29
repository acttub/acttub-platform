package com.acttub.actingapi.content.ads.domain;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntSupplier;

import com.acttub.actingapi.platform.web.Hashing;

/**
 * 칸 하나에 무엇을 띄울지 고른다(SOMA-876).
 *
 * <ol>
 *   <li>첫 연습을 끝내기 전이면 아무것도 없다(NONE) — 앱의 첫 사용자 홈과 같은 기준.</li>
 *   <li>Pro 면 어느 칸이든 아무것도 없다(NONE) — Pro 혜택 「광고 없음」.</li>
 *   <li>연습 중 칸(PRACTICE)은 무료 중 A/B 로 켠 사람만 받는다.</li>
 *   <li>칸과 규격 이미지가 맞는 학원 직접 광고(DIRECT).</li>
 *   <li>칸과 대상이 맞는 우리 앱 광고(HOUSE). 대상이 pro 인 광고는 Pro 가 광고를 안 받으므로 나가지 않는다.</li>
 *   <li>없으면 AdMob 으로 채운다(NETWORK).</li>
 * </ol>
 * 광고마다 보이지 않을 계정(excluded_user_ids)에 든 사람에게는 그 광고가 없는 것처럼 고른다(SOMA-1069) — 직접 광고가
 * 그것뿐이면 우리 앱 광고 → AdMob 으로 넘어간다.
 * 같은 단계 후보가 여럿이면 priority 가 가장 큰 것들 중에서 사람·날마다 하나로 돌린다.
 * 우리 앱 광고는 그렇게 고른 광고의 노출 비율(share_percent, 0~100)만큼의 확률로 나가고, 아니면 AdMob(NETWORK)이다 —
 * 칸을 열 때마다 난수 0~99 를 뽑아 비율보다 작으면 우리 광고다. 직접 광고도 비율만큼 먼저 나가고(100% 면 늘), 남은 몫이 우리 앱 → AdMob 순서다.
 * 비율에서 져 AdMob 으로 간 경우에는 그 우리 앱 광고를 {@code fallback} 으로 함께 준다 — 앱은 AdMob 이 안 채워지면
 * 칸을 접지 않고 이것을 그린다(SOMA-1030). 비율 0% 인 광고는 fallback 으로도 쓰지 않는다.
 */
public final class AdPicker {

    public enum Kind { DIRECT, HOUSE, NETWORK, NONE }

    /**
     * 고른 결과. {@code ad} 는 DIRECT·HOUSE 일 때만 있다. {@code fallback} 은 NETWORK 일 때만, AdMob 이 안 채워지면
     * 대신 그릴 우리 앱 광고다(없으면 null).
     */
    public record Pick(Kind kind, AdSlot slot, Ad ad, Ad fallback) {
        public Pick(Kind kind, AdSlot slot, Ad ad) {
            this(kind, slot, ad, null);
        }

        static Pick none(AdSlot slot) {
            return new Pick(Kind.NONE, slot, null);
        }
    }

    /**
     * @param practiced  첫 연습(코칭 노트·리딩 완료·챌린지 참여)을 한 번이라도 끝냈는가
     * @param pro        Pro 인가
     * @param practiceOn 연습 중 칸 A/B 에서 켠 쪽인가
     */
    public record Viewer(UUID userId, boolean practiced, boolean pro, boolean practiceOn) {
    }

    /** 칸에 나가는 것 하나와 그 몫(%, 소수 한 자리). {@code ad} 는 DIRECT·HOUSE 일 때만 있다. */
    public record Share(Kind kind, Ad ad, double percent) {
    }

    private static final int SHARE_FULL = AdDraft.SHARE_PERCENT_MAX;

    private AdPicker() {
    }

    public static Pick pick(AdSlot slot, Viewer viewer, List<Ad> candidates, LocalDate day) {
        return pick(slot, viewer, candidates, day, () -> ThreadLocalRandom.current().nextInt(100));
    }

    /** @param roll 우리 앱 광고 비율을 가를 난수(0~99)를 돌려준다 — 테스트에서 고정한다. 우리 광고를 고를 때만 한 번 부른다. */
    public static Pick pick(AdSlot slot, Viewer viewer, List<Ad> candidates, LocalDate day, IntSupplier roll) {
        if (!viewer.practiced() || viewer.pro()) {
            return Pick.none(slot);
        }
        // 전면 칸은 AdMob 전면 광고만 띄운다 — 학원·우리 앱 광고에는 전면 규격이 없다. 연습 중 배너 A/B 비율과 상관없이 칸 스위치로만
        // 켜고 끈다(SOMA-1085).
        if (slot.fullScreen()) {
            return new Pick(Kind.NETWORK, slot, null);
        }
        if (slot.phase() == AdSlot.Phase.PRACTICE && !viewer.practiceOn()) {
            return Pick.none(slot);
        }
        List<Ad> visible = candidates.stream().filter(ad -> !ad.excludes(viewer.userId())).toList();
        List<Ad> direct = direct(slot, visible);
        if (!direct.isEmpty()) {
            /* 직접 광고도 노출 비율(share_percent)만큼만 나간다. 100% 면 난수 없이 늘 나간다.
               지면 같은 난수를 직접 광고 몫만큼 당겨 우리 앱 광고에 넘긴다 — 그래서 한 칸의 비율이
               직접 → 우리 앱 → AdMob 순서로 쌓인다(예: 직접 20 · 우리 앱 30 이면 AdMob 50). */
            Ad chosen = rotate(direct, viewer.userId(), slot, day);
            if (chosen.sharePercent() >= AdDraft.SHARE_PERCENT_MAX) {
                return new Pick(Kind.DIRECT, slot, chosen);
            }
            int drawn = roll.getAsInt();
            if (drawn < chosen.sharePercent()) {
                return new Pick(Kind.DIRECT, slot, chosen);
            }
            int rest = drawn - chosen.sharePercent();
            roll = () -> rest;
        }
        List<Ad> house = house(slot, visible);
        if (!house.isEmpty()) {
            Ad chosen = rotate(house, viewer.userId(), slot, day);
            if (roll.getAsInt() < chosen.sharePercent()) {
                return new Pick(Kind.HOUSE, slot, chosen);
            }
            return new Pick(Kind.NETWORK, slot, null, chosen.sharePercent() > 0 ? chosen : null);
        }
        return new Pick(Kind.NETWORK, slot, null);
    }

    /**
     * 이 칸에 지금 나가는 것과 그 몫(%). 첫 연습을 끝낸 무료 회원이 받는 확률이다. {@link #pick} 과 같은 후보와 비율을 쓴다. 번갈아 나가는 광고끼리는 몫을 고르게 나눈다. 광고마다 보이지 않을 계정과 빈도 상한은 사람마다 달라 넣지 않는다.
     *
     * @param practicePercent 연습 중 칸 A/B 에서 켠 사람의 비율. 끈 사람 몫은 NONE 으로 낸다
     */
    public static List<Share> shares(AdSlot slot, List<Ad> candidates, int practicePercent) {
        double on = slot.phase() == AdSlot.Phase.PRACTICE && !slot.fullScreen() ? clampPercent(practicePercent) / 100.0 : 1;
        List<Ad> direct = slot.fullScreen() ? List.of() : top(direct(slot, candidates));
        List<Ad> house = slot.fullScreen() ? List.of() : top(house(slot, candidates));
        double[] directPercent = new double[direct.size()];
        double[] housePercent = new double[house.size()];
        double network = 0;
        // rotate 는 직접 광고와 우리 앱 광고를 같은 해시로 고르므로 둘의 짝이 정해져 있다. 해시의 나머지가 될 수 있는 값을 모두 돈다.
        int turns = Math.max(1, direct.size()) * Math.max(1, house.size());
        for (int turn = 0; turn < turns; turn++) {
            int rest = SHARE_FULL;
            if (!direct.isEmpty()) {
                int index = turn % direct.size();
                int share = clampPercent(direct.get(index).sharePercent());
                directPercent[index] += (double) share / turns;
                rest -= share;
            }
            if (!house.isEmpty()) {
                int index = turn % house.size();
                int share = Math.min(rest, clampPercent(house.get(index).sharePercent()));
                housePercent[index] += (double) share / turns;
                rest -= share;
            }
            network += (double) rest / turns;
        }
        List<Share> shares = new ArrayList<>();
        for (int index = 0; index < direct.size(); index++) {
            add(shares, Kind.DIRECT, direct.get(index), directPercent[index] * on);
        }
        for (int index = 0; index < house.size(); index++) {
            add(shares, Kind.HOUSE, house.get(index), housePercent[index] * on);
        }
        add(shares, Kind.NETWORK, null, network * on);
        add(shares, Kind.NONE, null, SHARE_FULL * (1 - on));
        return List.copyOf(shares);
    }

    private static void add(List<Share> shares, Kind kind, Ad ad, double percent) {
        double rounded = Math.round(percent * 10) / 10.0;
        if (rounded > 0) {
            shares.add(new Share(kind, ad, rounded));
        }
    }

    /** 이 칸에 나갈 수 있는 직접 광고 — 칸 규격 이미지와 열 수 있는 링크가 있어야 한다. */
    private static List<Ad> direct(AdSlot slot, List<Ad> candidates) {
        return candidates.stream()
                .filter(ad -> Ad.DIRECT.equals(ad.kind()) && ad.targets(slot) && ad.imageFor(slot.size()) != null
                        && AdRules.validLink(ad.linkUrl()))
                .toList();
    }

    /** 이 칸에 나갈 수 있는 우리 앱 광고. Pro 는 광고를 받지 않으므로 대상이 pro 인 광고는 나가지 않는다. */
    private static List<Ad> house(AdSlot slot, List<Ad> candidates) {
        return candidates.stream()
                .filter(ad -> Ad.HOUSE.equals(ad.kind()) && ad.targets(slot) && !"pro".equals(ad.audience())
                        && hasPath(ad) && (ad.imageFor(slot.size()) != null || !Ad.blank(ad.headline())))
                .toList();
    }

    private static boolean hasPath(Ad ad) {
        return ad.appPath() != null && ad.appPath().startsWith("/");
    }

    /** 우선순위가 가장 큰 광고들. 순서는 id 로 고정한다. */
    private static List<Ad> top(List<Ad> ads) {
        int top = ads.stream().mapToInt(Ad::priority).max().orElse(0);
        return ads.stream()
                .filter(ad -> ad.priority() == top)
                .sorted(Comparator.comparing(Ad::id))
                .toList();
    }

    private static Ad rotate(List<Ad> ads, UUID userId, AdSlot slot, LocalDate day) {
        List<Ad> best = top(ads);
        return best.get(bucket(userId + ":" + slot.key() + ":" + day, best.size()));
    }

    private static int clampPercent(int percent) {
        return Math.max(0, Math.min(SHARE_FULL, percent));
    }

    /**
     * 연습 중 칸 A/B 에서 켠 쪽인가. 사용자 id 해시로 고정 배정한다 — 같은 사람은 비율이 같으면 늘 같은 쪽이다.
     * {@code percent} 는 0~100, 범위 밖은 잘라 쓴다.
     */
    public static boolean practiceOn(UUID userId, int percent) {
        return bucket("ads-practice:" + userId, 100) < clampPercent(percent);
    }

    static int bucket(String seed, int buckets) {
        byte[] hash = Hashing.sha256(seed);
        int value = ((hash[0] & 0xff) << 24) | ((hash[1] & 0xff) << 16) | ((hash[2] & 0xff) << 8) | (hash[3] & 0xff);
        return Math.floorMod(value, buckets);
    }
}

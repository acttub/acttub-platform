import { useIsFocused } from 'expo-router/react-navigation';
import { Image } from 'expo-image';
import { useRouter, type Href } from 'expo-router';
import { useEffect, useRef, useState, useSyncExternalStore, type ReactNode } from 'react';
import { Linking, Platform, Pressable, StyleSheet, Text, useWindowDimensions, View, type StyleProp, type ViewStyle, type ViewInstance } from 'react-native';

import { palette } from '@/constants/palette';
import {
  AD_LABEL,
  AD_RADIUS,
  AD_SIZES,
  AD_SLOTS,
  adRequestConfigFor,
  bannerUnitFor,
  isHttpLink,
  renderableKind,
  shouldRequestSlot,
  type AdSlotKey,
  type AdSlotPick,
} from '@/lib/ads';
import { isAdMobReady, loadBannerModule, subscribeAdMobReady } from '@/lib/ads-native';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { kstDate } from '@/lib/auditions';
import { adsOffFor, subscribeAdsOff } from '@/lib/ads-off';
import { useAuth } from '@/lib/auth';
import { isKorean, translate as t } from '@/lib/i18n';
import { getFirstTimeState, subscribeFirstTimeState } from '@/lib/practice/first-time';

const API_URL = process.env.EXPO_PUBLIC_API_URL;

/** 칸마다 마지막으로 받은 결과. 같은 화면에 다시 오면 이것으로 바로 그리고 뒤에서 새로 받는다(칸이 깜빡이지 않게). */
const lastPick = new Map<AdSlotKey, AdSlotPick>();

/**
 * AdMob 이 채우지 못해(대체 광고도 없어) 칸을 접은 시각. 이 시간 안에 같은 칸이 다시 그려져도 띄를 다시 열지 않는다 —
 * 접힌 뒤 다시 생기면 아래 카드를 밀어낸다(11/3 폰 QA: 홈에서 자리 → 접힘 → 광고가 다시 들어오며 카드를 밀었다).
 */
const networkFailedAt = new Map<AdSlotKey, number>();
export const NETWORK_FAILED_HOLD_MS = 60_000;

function heldAfterFailure(slot: AdSlotKey, now: number = Date.now()): boolean {
  const at = networkFailedAt.get(slot);
  return at !== undefined && now - at < NETWORK_FAILED_HOLD_MS;
}

/** 테스트용 — 접힘 기억을 ms 만큼 오래된 것으로 만든다. */
export function ageAdSlotFailuresForTest(ms: number): void {
  networkFailedAt.forEach((at, key) => networkFailedAt.set(key, at - ms));
}

/** 테스트용 — 칸별 기억을 비운다. */
export function resetAdSlotMemoryForTest(): void {
  lastPick.clear();
  networkFailedAt.clear();
}

type Props = {
  slot: AdSlotKey;
  /**
   * 받기 전에 자리를 잡을지(기본 잡는다). 지난번에 이 칸이 비었던 화면(Pro·광고 없음)은 false 로 넘겨, 자리를 잡았다가 접히며
   * 아래가 올라가지 않게 한다.
   */
  reserve?: boolean;
  /** 칸이 보이는지가 정해질 때마다 알린다(받는 중에는 부르지 않는다). 화면이 뼈대의 광고 자리를 맞추는 데 쓴다. */
  onShownChange?: (shown: boolean) => void;
  /** 바깥 여백 등. 칸이 비면(NONE) 이 스타일도 함께 사라진다. */
  style?: StyleProp<ViewStyle>;
  /** AdMob 배너를 기다리는 시간(ms). 테스트에서만 줄인다. */
  fillTimeoutMs?: number;
  /**
   * 화면 아래 탭바 위에 붙이는 고정 배너(게시판). 좌우 끝까지 채운다 — AdMob 은 규격 크기 배너를 화면 폭 띠 가운데에 두고,
   * 학원·우리 앱 이미지는 모서리 없이 규격 비율로 꽉 채운다. 받기 전 자리는 높이 50.
   */
  anchored?: boolean;
  /** AdMob 배너 양옆 띠를 연한 회색 대신 화면 바탕색으로(연습 탭, 12/8). */
  plainBand?: boolean;
};

/**
 * 광고 칸 하나(SOMA-876). 서버(GET /v2/ads)가 고른 대로 학원·우리 앱 이미지 배너, AdMob 배너, 또는 아무것도 그리지 않는다.
 *
 * - 받기 전에는 칸 규격 비율의 빈 자리를 먼저 잡는다(스켈레톤 없이) — 받은 뒤 화면이 밀리지 않게.
 * - 첫 연습 전 사용자(lib/practice/first-time 'first')는 서버에 묻지 않고 처음부터 비운다.
 * - AdMob 이 안 채워지면(실패·시간 초과) 칸을 접지 않고 서버가 함께 준 우리 앱 광고(fallback, 예: Pro 홍보)로 채운다(SOMA-1030).
 *   fallback 이 없거나 그 이미지도 깨지면 그때 접는다.
 * - 이미지형은 칸 폭에 맞춰 비율을 지키고 모서리 16, 오른쪽 위에 「광고」 라벨. AdMob 배너는 같은 자리 가운데에 두고,
 *   광고 위에 우리 요소를 덮지 않는다(AdMob 정책 — 배너는 자체 광고 표시를 갖는다).
 */
/** AdMob 배너가 이 시간 안에 안 채워지면 칸을 접는다. */
export const NETWORK_FILL_TIMEOUT_MS = 6000;

export function AdSlot({ slot, style, fillTimeoutMs = NETWORK_FILL_TIMEOUT_MS, anchored = false, reserve = true, onShownChange, plainBand = false }: Props) {
  const router = useRouter();
  const { profile, user } = useAuth();
  const adsOffUser = useSyncExternalStore(subscribeAdsOff, adsOffFor, adsOffFor);
  const firstTime = useSyncExternalStore(subscribeFirstTimeState, getFirstTimeState, getFirstTimeState);
  const [pick, setPick] = useState<AdSlotPick | null>(() => lastPick.get(slot) ?? null);
  const [loaded, setLoaded] = useState(() => lastPick.has(slot));
  const adMobReady = useSyncExternalStore(subscribeAdMobReady, isAdMobReady, isAdMobReady);
  // 방금 AdMob 이 못 채워 접힌 칸이면 이번에는 열지 않는다 — 접힌 뒤 다시 생기면 카드를 밀어낸다.
  const [held] = useState(() => heldAfterFailure(slot));
  const [failed, setFailed] = useState(false);
  const [fallbackFailed, setFallbackFailed] = useState(false);
  const impressed = useRef<string | null>(null);
  // 화면이 한 번이라도 보였는지(SOMA-1075). 숨은 화면(코칭 끝 뒤의 홈 등)에서는 어떤 광고인지(getAdSlot)만 미리 받고,
  // 우리 광고 노출 기록·AdMob 배너 붙이기·채움 시간 재기는 보인 뒤에 한다 — 보지 않은 광고를 노출로 세지 않게.
  const focused = useIsFocused();
  const [seen, setSeen] = useState(focused);
  useEffect(() => {
    if (focused) setSeen(true);
  }, [focused]);
  // 이미지(또는 글) 광고가 그려진 광고 id — 보인 뒤에 노출 1회로 센다.
  const [drawn, setDrawn] = useState<string | null>(null);
  useEffect(() => {
    if (!seen || !drawn || impressed.current === drawn) return;
    impressed.current = drawn;
    api.recordAdEvent(drawn, slot, 'impression').catch(() => undefined);
  }, [seen, drawn, slot]);
  const request = shouldRequestSlot(firstTime) && !held;
  // AdMob 배너가 채워지지 않으면 실패 신호 없이 빈 상자만 남아 화면 위에 빈 공간이 생겼다(11/2 폰 QA).
  // 정해진 시간 안에 안 채워지면 칸을 접는다. 채워진 배너는 그대로 둔다.
  const [networkFilled, setNetworkFilled] = useState(false);
  const waitingNetwork = seen && request && loaded && !failed && !networkFilled && renderableKind(pick, { korean: isKorean() }) === 'NETWORK';
  // AdMob 이 못 채웠다 — 대체 광고가 없으면 접히므로, 잠시 다시 열지 않게 적어 둔다.
  const failNetwork = () => {
    if (!pick?.fallback) networkFailedAt.set(slot, Date.now());
    setFailed(true);
  };
  useEffect(() => {
    if (!waitingNetwork) return undefined;
    // 채움 시간은 AdMob 초기화가 끝나 배너를 붙인 뒤부터 잰다. 초기화가 그 두 배보다 오래 걸리면 그때 접는다.
    const timer = setTimeout(() => failNetwork(), adMobReady ? fillTimeoutMs : fillTimeoutMs * 2);
    return () => clearTimeout(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [waitingNetwork, adMobReady, fillTimeoutMs]);

  useEffect(() => {
    if (!request) return;
    let alive = true;
    api
      .getAdSlot(slot)
      .then((next) => {
        if (!alive) return;
        lastPick.set(slot, next);
        setPick(next);
        setFailed(heldAfterFailure(slot));
        setFallbackFailed(false);
      })
      .catch(() => {
        // 게스트(403)·네트워크 오류 — 칸을 비운다
        if (alive && !lastPick.has(slot)) setPick(null);
      })
      .finally(() => {
        if (alive) setLoaded(true);
      });
    return () => {
      alive = false;
    };
  }, [slot, request]);

  const korean = isKorean();
  const baseKind = renderableKind(pick, { korean });
  const banner = baseKind === 'NETWORK' ? loadBannerModule() : null;
  // AdMob 이 실패·시간 초과(또는 이 빌드에 AdMob 모듈이 없음)면 서버가 함께 준 우리 앱 광고로 채운다.
  const fallback =
    pick && baseKind === 'NETWORK' && (failed || !banner) && !fallbackFailed && pick.fallback &&
    renderableKind({ ...pick, kind: 'HOUSE', ad: pick.fallback }, { korean }) === 'HOUSE'
      ? pick.fallback
      : null;
  const kind = fallback ? 'HOUSE' : failed ? 'NONE' : baseKind;
  // 보이는지 정해졌으면 알린다 — 받는 중(null)에는 알리지 않는다.
  const shown: boolean | null = !request || !loaded ? null : kind !== 'NONE' && !!pick && (kind !== 'NETWORK' || !!banner);
  useEffect(() => {
    if (shown !== null) onShownChange?.(shown);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [shown]);
  if (!request) return null;
  // 방금 Pro 가 됐으면 이미 받은 광고도 그리지 않는다.
  if (adsOffUser && adsOffUser === user?.id) return null;

  const size = pick?.size ?? AD_SLOTS[slot].size;
  const spec = AD_SIZES[size];
  // 배너(320×50·320×100)는 화면 좌우 끝까지 붙인다(11/2 사용자 「배너 광고 다 양옆에 붙여」). 300×250 은 그대로 가운데.
  const bleed = anchored || AD_SLOTS[slot].size !== 'MEDIUM_RECTANGLE';
  const box = [styles.box, { aspectRatio: spec.width / spec.height }];

  if (!loaded) {
    if (!reserve) return null;
    if (bleed) {
      return (
        <FullBleed>
          <View style={[styles.box, { height: spec.height }, style]} accessibilityElementsHidden importantForAccessibility="no-hide-descendants" />
        </FullBleed>
      );
    }
    return <View style={[box, style]} accessibilityElementsHidden importantForAccessibility="no-hide-descendants" />;
  }

  if (kind === 'NONE' || !pick) return null;

  if (kind === 'NETWORK') {
    if (!banner) return null;
    const { BannerAd, BannerAdSize } = banner;
    // AdMob 은 규격 크기(320×50·320×100)로 받아 가운데 두고, 좌우 끝까지 연한 띠를 깐다(11/3 폰 QA).
    // 적응형(ANCHORED·INLINE)은 폭에 안 맞는 광고를 받으면 양옆·위아래를 검게 채우거나 납작하게 줄였다 — 광고마다 달라 막을 수 없다.
    // 규격 크기는 늘 그 크기로 그려져 검은 띠·눌림이 없고, 띠가 화면 폭을 채워 좌우에 붙은 배너로 보인다.
    const bannerSize = BannerAdSize[size];
    return (
      <FullBleed on={bleed}>
        <View style={[bleed ? [styles.box, plainBand ? styles.bandPlain : styles.band, { height: spec.height }] : box, styles.network, style]} ph-no-capture>
          {/* AdMob 초기화가 끝나기 전이나 화면이 아직 안 보였으면 띄만 깔아 자리를 지킨다. */}
          {adMobReady && seen && (
            <BannerAd
              unitId={bannerUnitFor(slot, Platform.OS === 'ios' ? 'ios' : 'android', API_URL)}
              size={bannerSize}
              requestOptions={{
                requestNonPersonalizedAdsOnly: adRequestConfigFor(profile.me?.profile?.birth_date, kstDate())
                  .requestNonPersonalizedAdsOnly,
              }}
              onAdLoaded={() => {
                networkFailedAt.delete(slot);
                setNetworkFilled(true);
                logEvent('ad_network_loaded', { slot });
              }}
              onAdFailedToLoad={() => failNetwork()}
            />
          )}
        </View>
      </FullBleed>
    );
  }

  const ad = fallback ?? pick.ad!;
  const onImpression = () => setDrawn(ad.id);
  const onPress = () => {
    api.recordAdEvent(ad.id, slot, 'click').catch(() => undefined);
    if (kind === 'DIRECT') {
      // 상세는 광고주 쪽 페이지다 — 앱 밖 브라우저로 바로 연다
      if (isHttpLink(ad.link_url)) Linking.openURL(ad.link_url).catch(() => undefined);
    } else if (ad.app_path) {
      router.push(ad.app_path as Href);
    }
  };

  return (
    <FullBleed on={bleed}>
    <Pressable
      style={[box, styles.creative, bleed && styles.flush, style]}
      onPress={onPress}
      accessibilityRole="button"
      accessibilityLabel={`광고 ${ad.advertiser_name ?? ad.headline ?? ''}`.trim()}
      ph-label={`ad_${slot}`}
    >
      {ad.image_url ? (
        <Image
          source={{ uri: ad.image_url }}
          style={StyleSheet.absoluteFill}
          contentFit="cover"
          onLoad={onImpression}
          onError={() => (fallback ? setFallbackFailed(true) : setFailed(true))}
        />
      ) : (
        <View style={styles.textAd} onLayout={onImpression}>
          <Text style={styles.headline} numberOfLines={size === 'BANNER' ? 1 : 2}>
            {ad.headline}
          </Text>
          {ad.body && size !== 'BANNER' ? (
            <Text style={styles.body} numberOfLines={size === 'MEDIUM_RECTANGLE' ? 4 : 1}>
              {ad.body}
            </Text>
          ) : null}
        </View>
      )}
      <View style={styles.label} pointerEvents="none">
        <Text style={styles.labelText}>{t('common.adLabel')}</Text>
      </View>
    </Pressable>
    </FullBleed>
  );
}

/**
 * 안의 칸을 화면 좌우 끝까지 넓힌다. 바깥 칸은 부모 폭 그대로 두고 화면에서의 왼쪽 위치를 재서, 안쪽을 그만큼 왼쪽으로 당기고
 * 화면 폭으로 늘린다(부모 좌우 여백이 화면마다 달라도 같은 결과). 바깥 칸은 움직이지 않아 다시 재도 값이 같다.
 */
function FullBleed({ on = true, children }: { on?: boolean; children: ReactNode }) {
  const ref = useRef<ViewInstance>(null);
  const { width } = useWindowDimensions();
  const [left, setLeft] = useState<number | null>(null);
  if (!on) return <>{children}</>;
  return (
    <View ref={ref} onLayout={() => ref.current?.measureInWindow((x) => setLeft(Math.round(x)))}>
      <View style={left === null ? undefined : { marginLeft: -left, width }}>{children}</View>
    </View>
  );
}

const styles = StyleSheet.create({
  // width 100% 에 바깥 여백(marginHorizontal)이 더해지면 부모보다 넓어져 오른쪽이 잘린다(12/9 폰 QA, 분석 대기 300×250).
  // stretch 는 여백을 뺀 폭을 채운다.
  box: {
    alignSelf: 'stretch',
  },
  network: {
    alignItems: 'center',
    justifyContent: 'center',
  },
  flush: { borderRadius: 0 },
  band: { backgroundColor: palette.bgSoft },
  // 연습 탭(12/8 사용자 「연한 띠 쓰지 말고 우리 배경색」) — 규격 배너 양옆을 화면 바탕과 같은 색으로 둔다. 다른 화면은 연한 띠 그대로.
  bandPlain: { backgroundColor: palette.bg },
  creative: {
    borderRadius: AD_RADIUS,
    overflow: 'hidden',
    backgroundColor: palette.bgSoft,
  },
  textAd: {
    flex: 1,
    justifyContent: 'center',
    paddingHorizontal: 16,
    paddingVertical: 10,
    gap: 4,
  },
  headline: {
    fontSize: 15,
    fontFamily: 'Pretendard-SemiBold',
    color: palette.text,
  },
  body: {
    fontSize: 13,
    fontFamily: 'Pretendard',
    color: palette.textSub,
  },
  label: {
    position: 'absolute',
    top: AD_LABEL.inset,
    right: AD_LABEL.inset,
    backgroundColor: AD_LABEL.background,
    borderRadius: AD_LABEL.radius,
    paddingHorizontal: 5,
    paddingVertical: 1,
  },
  labelText: {
    color: '#FFFFFF',
    fontSize: AD_LABEL.fontSize,
    fontFamily: 'Pretendard-SemiBold',
  },
});

import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { Image, Platform, StyleSheet, Text, View, type StyleProp, type ViewProps, type ViewStyle } from 'react-native';

import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { nativeListAllowed, nativeUnitFor, type NativeListSlot } from '@/lib/ads';
import { isAdMobReady, nonPersonalizedAdsOnly, subscribeAdMobReady } from '@/lib/ads-native';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { billingClosed } from '@/lib/billing';
import { translate as t } from '@/lib/i18n';
import { getFirstTimeState, subscribeFirstTimeState } from '@/lib/practice/first-time';
import { useSeenOnce } from '@/hooks/use-seen-once';

/**
 * 목록 사이 네이티브 광고(11/29) — 게시판 글 목록·배우들이 연 챌린지·오디션 목록의 8번째·16번째… 글 뒤.
 *
 * - 화면마다 useNativeListAds 로 광고 묶음 하나를 둔다. 자리(순번)마다 광고 하나를 불러 두고, 같은 화면에서 그 자리가 다시 그려지면
 *   같은 광고 객체를 다시 쓴다. 화면을 떠나면(언마운트) 불러 둔 광고를 모두 destroy 한다.
 * - Pro·첫 사용자·구독 상태 모름이면 불러오지 않는다. 불러오기 전과 실패하면 자리를 두지 않는다(빈 칸 없음).
 * - 청소년 등급(G·비맞춤)은 AdMob 전역 요청 설정과 nonPersonalizedAdsOnly 를 그대로 쓴다. 동의(ATT/UMP)도 기존 초기화 흐름 그대로다.
 * - 모양은 그 목록의 줄·카드 스타일(style)을 받아 같은 여백·테두리로 그린다. 「광고」 표시·광고주·아이콘(없으면 미디어)·제목·본문·행동 버튼.
 *   AdChoices 아이콘은 SDK 가 광고 칸 오른쪽 위에 얹는다.
 */

type NativeAdLike = {
  headline: string;
  body: string;
  callToAction: string;
  advertiser: string | null;
  icon: { url: string } | null;
  mediaContent: unknown;
  destroy: () => void;
  addAdEventListener: (type: string, listener: () => void) => { remove: () => void } | void;
};

type AdsModule = {
  NativeAd: { createForAdRequest: (unit: string, options: object) => Promise<NativeAdLike> };
  NativeAdView: React.ComponentType<ViewProps & { nativeAd: NativeAdLike }>;
  NativeAsset: React.ComponentType<{ assetType: string; children: React.ReactElement }>;
  NativeMediaView: React.ComponentType<{ style?: StyleProp<ViewStyle>; resizeMode?: 'cover' | 'contain' | 'stretch' }>;
  NativeAssetType: Record<'HEADLINE' | 'BODY' | 'CALL_TO_ACTION' | 'ADVERTISER' | 'ICON', string>;
  NativeAdEventType: { CLICKED: string };
};

function loadNativeModule(): AdsModule | null {
  try {
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const module = require('react-native-google-mobile-ads');
    return module?.NativeAd && module?.NativeAdView ? (module as AdsModule) : null;
  } catch {
    return null;
  }
}

const API_URL = process.env.EXPO_PUBLIC_API_URL;

type Entry = NativeAdLike | 'loading' | 'failed';

export type NativeListAds = {
  slot: NativeListSlot;
  module: AdsModule | null;
  /** 불러와도 되는가(무료·첫 사용자 아님·모듈 있음). */
  allowed: () => boolean;
  ad: (ordinal: number) => NativeAdLike | null;
  request: (ordinal: number) => void;
  subscribe: (listener: () => void) => () => void;
  version: () => number;
};

/** 화면 하나의 네이티브 광고 묶음. 화면을 떠나면 불러 둔 광고를 destroy 한다. */
export function useNativeListAds(slot: NativeListSlot): NativeListAds {
  const firstTime = useSyncExternalStore(subscribeFirstTimeState, getFirstTimeState, getFirstTimeState);
  const [billing, setBilling] = useState<'free' | 'pro' | 'unknown'>('unknown');
  const [module] = useState(() => (Platform.OS === 'web' ? null : loadNativeModule()));
  const unit = nativeUnitFor(Platform.OS === 'ios' ? 'ios' : 'android', API_URL);
  const seen = useSeenOnce();
  const usable = seen && !!module && !!unit;

  // 첫 사용자가 아니고 광고 모듈이 있을 때만 구독 상태를 묻는다. 결제 기능이 닫혀 있으면(404) 모두 무료다.
  useEffect(() => {
    if (!usable || firstTime === 'first' || billing !== 'unknown') return;
    let alive = true;
    Promise.resolve()
      .then(() => api.billingMe())
      .then(
        (me) => alive && setBilling(me?.pro === true ? 'pro' : me?.pro === false ? 'free' : 'unknown'),
        (error) => alive && billingClosed(error) && setBilling('free'),
      );
    return () => {
      alive = false;
    };
  }, [usable, firstTime, billing]);

  const allowedNow = usable && nativeListAllowed({ firstTime, billing });
  const state = useRef({ allowed: allowedNow, entries: new Map<number, Entry>(), listeners: new Set<() => void>(), version: 0, gone: false });
  const notify = () => {
    state.current.version += 1;
    state.current.listeners.forEach((listener) => listener());
  };
  useEffect(() => {
    if (state.current.allowed === allowedNow) return;
    state.current.allowed = allowedNow;
    notify();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [allowedNow]);

  const [ads] = useState<NativeListAds>(() => ({
    slot,
    module,
    allowed: () => state.current.allowed,
    ad: (ordinal) => {
      const entry = state.current.entries.get(ordinal);
      return entry && entry !== 'loading' && entry !== 'failed' ? entry : null;
    },
    request: (ordinal) => {
      const s = state.current;
      if (!s.allowed || s.gone || !module || !unit || s.entries.has(ordinal) || !isAdMobReady()) return;
      s.entries.set(ordinal, 'loading');
      Promise.resolve()
        .then(() => module.NativeAd.createForAdRequest(unit, { requestNonPersonalizedAdsOnly: nonPersonalizedAdsOnly() }))
        .then(
          (ad) => {
            if (s.gone) {
              ad.destroy();
              return;
            }
            try {
              ad.addAdEventListener(module.NativeAdEventType.CLICKED, () => logEvent('ad_native_click', { slot }));
            } catch {
              // 이벤트를 못 걸어도 광고는 그린다
            }
            s.entries.set(ordinal, ad);
            logEvent('ad_native_loaded', { slot });
            notify();
          },
          () => {
            if (s.gone) return;
            s.entries.set(ordinal, 'failed');
            logEvent('ad_native_failed', { slot });
          },
        );
    },
    subscribe: (listener) => {
      state.current.listeners.add(listener);
      return () => {
        state.current.listeners.delete(listener);
      };
    },
    version: () => state.current.version,
  }));

  useEffect(() => {
    const s = state.current;
    s.gone = false;
    return () => {
      s.gone = true;
      s.entries.forEach((entry) => {
        if (entry !== 'loading' && entry !== 'failed') {
          try {
            entry.destroy();
          } catch {
            // 이미 지워진 광고
          }
        }
      });
      s.entries.clear();
    };
  }, []);

  return ads;
}

/**
 * 목록의 한 자리. style 은 그 목록의 줄·카드 스타일(여백·테두리)을 그대로 넘긴다.
 * 광고가 없으면(불러오는 중·실패·Pro) 아무것도 그리지 않는다.
 */
export function NativeListAd({ ads, ordinal, style }: { ads: NativeListAds; ordinal: number; style?: StyleProp<ViewStyle> }) {
  useSyncExternalStore(ads.subscribe, ads.version, ads.version);
  const ready = useSyncExternalStore(subscribeAdMobReady, isAdMobReady, isAdMobReady);
  const allowed = ads.allowed();
  useEffect(() => {
    if (ready && allowed) ads.request(ordinal);
  }, [ads, ordinal, ready, allowed]);

  const ad = allowed ? ads.ad(ordinal) : null;
  const module = ads.module;
  if (!ad || !module || !ad.headline) return null;
  const { NativeAdView, NativeAsset, NativeMediaView, NativeAssetType } = module;
  return (
    <NativeAdView nativeAd={ad} style={style} testID="native-list-ad">
      <View style={styles.inner} ph-no-capture>
        {ad.icon?.url ? (
          <NativeAsset assetType={NativeAssetType.ICON}>
            <Image source={{ uri: ad.icon.url }} style={styles.icon} />
          </NativeAsset>
        ) : ad.mediaContent ? (
          <NativeMediaView style={styles.icon} resizeMode="cover" />
        ) : null}
        <View style={styles.text}>
          <View style={styles.top}>
            <Text style={styles.badge}>{t('common.adLabel')}</Text>
            {ad.advertiser ? (
              <NativeAsset assetType={NativeAssetType.ADVERTISER}>
                <Text style={styles.advertiser} numberOfLines={1}>
                  {ad.advertiser}
                </Text>
              </NativeAsset>
            ) : null}
          </View>
          <NativeAsset assetType={NativeAssetType.HEADLINE}>
            <Text style={styles.headline} numberOfLines={1}>
              {ad.headline}
            </Text>
          </NativeAsset>
          {ad.body ? (
            <NativeAsset assetType={NativeAssetType.BODY}>
              <Text style={styles.body} numberOfLines={1}>
                {ad.body}
              </Text>
            </NativeAsset>
          ) : null}
          {ad.callToAction ? (
            <NativeAsset assetType={NativeAssetType.CALL_TO_ACTION}>
              <Text style={styles.cta} numberOfLines={1}>
                {ad.callToAction}
              </Text>
            </NativeAsset>
          ) : null}
        </View>
      </View>
    </NativeAdView>
  );
}

const styles = StyleSheet.create({
  // 넘겨받은 줄 스타일이 가로(게시판·오디션)든 세로(챌린지)든 안쪽이 줄 폭을 채우게.
  inner: { flexGrow: 1, flexShrink: 1, flexDirection: 'row', alignItems: 'center', gap: space[3] },
  // 게시판 줄 썸네일과 같은 64.
  icon: { width: 64, height: 64, borderRadius: radius.sm, backgroundColor: palette.bgSoft },
  text: { flex: 1, minWidth: 0, gap: space[1] },
  top: { flexDirection: 'row', alignItems: 'center', gap: space[1.5] },
  badge: {
    ...type.micro,
    color: palette.textSub,
    backgroundColor: palette.bgSoft,
    borderRadius: radius.xs,
    overflow: 'hidden',
    paddingHorizontal: space[1.5],
    paddingVertical: 2,
  },
  advertiser: { ...type.micro, flexShrink: 1, color: palette.textMeta },
  headline: { ...type.body2Bold, color: palette.text },
  body: { ...type.caption, color: palette.textSub },
  cta: {
    ...type.captionBold,
    alignSelf: 'flex-start',
    color: palette.blueDeep,
    backgroundColor: palette.blueSoft,
    borderRadius: radius.full,
    overflow: 'hidden',
    paddingHorizontal: space[3],
    paddingVertical: space[1],
    marginTop: space[1],
  },
});

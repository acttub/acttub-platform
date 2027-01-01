/**
 * 전면 광고 띄우기(SOMA-1085) — 코칭 분석 대기, 대본 나누기 시작, 리딩 끝(결과로 넘어갈 때), 코칭 끝(오늘 코칭 끝으로 넘어갈 때, 11/29).
 *
 * show(slot) 는 서버(GET /v2/ads)에 칸을 묻고, NETWORK 이면(무료·첫 연습 뒤·칸 스위치 켜짐) 3분 간격과 AdMob 준비를 확인한 뒤
 * AdMob 전면 광고를 띄운다. 광고를 못 불러오면 광고 없이 끝난다 — 부르는 화면은 기다리지 않아도 되고, 기다리더라도 몇 초 안에 끝난다.
 * 첫 사용자 여부는 화면에 들어온 때의 값을 쓴다(첫 리딩을 막 끝낸 순간에는 이미 연습한 사람으로 바뀌어 있다).
 */
import { useCallback, useRef } from 'react';
import { AppState, Platform } from 'react-native';

import { fullScreenDue, interstitialUnitFor, type FullScreenSlotKey } from '@/lib/ads';
import { isAdMobReady, loadAdModule, nonPersonalizedAdsOnly } from '@/lib/ads-native';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { getFirstTimeState } from '@/lib/practice/first-time';

const API_URL = process.env.EXPO_PUBLIC_API_URL;

/** 마지막으로 전면 광고를 닫은 시각 — 앱을 켜 둔 동안 3분 간격을 지킨다. */
let lastShownAt: number | null = null;
/** 이미 하나를 띄우는 중이면 겹쳐 띄우지 않는다. */
let showing = false;

export type FullScreenResult = 'shown' | 'skipped';

/**
 * 광고를 어떻게 봤는지(SOMA-1129). watchedMs 는 광고가 열린 때부터 닫힌 때까지다 — 보는 중 앱을 벗어났다 돌아오면 그 시간도 들어간다.
 * leftApp 은 iOS 에서만 잰다: 안드로이드는 광고가 따로 화면(Activity)으로 떠서 광고를 보는 동안에도 앱이 백그라운드로 보인다.
 */
export type AdWatch = { watchedMs: number | null; clicked: boolean; leftApp: boolean };
export type AdWatchHooks = {
  /** 광고가 화면에 떴다. */
  onOpened?: () => void;
  /** 광고를 보는 중 앱을 벗어났다(광고를 눌러 나간 경우는 빼고). iOS 만. */
  onLeftApp?: (watchedMs: number) => void;
  /** 광고가 닫혔다(또는 못 띄우고 끝났다). */
  onDone?: (watch: AdWatch) => void;
};

/** 보상형은 지급 신호를 받은 뒤 닫혀야 earned다. 지급 전에 닫으면 closed이고 띄우지 못하면 failed다. */
export type RewardedResult = 'earned' | 'closed' | 'failed';

type AdModule = typeof import('react-native-google-mobile-ads');
type Session<Result> = {
  off: (() => void)[];
  settled: boolean;
  loaded: boolean;
  finish: (result?: Result) => void;
};

/**
 * 전면·보상형 모두 구독을 마친 뒤에만 불러온다. 제한 시간은 불러오기까지만 잰다.
 * 한 번 끝난 광고는 늦게 준비돼도 띄우지 않고, 구독을 모두 푼 다음에 결과를 알린다.
 */
function showAd<Result>(
  loadTimeoutMs: number,
  failure: Result,
  connect: (sdk: AdModule, session: Session<Result>) => { load(): void },
  onDone?: () => void,
): Promise<Result> {
  return new Promise((resolve) => {
    const sdk = loadAdModule();
    if (!sdk) return resolve(failure);
    const session: Session<Result> = {
      off: [],
      settled: false,
      loaded: false,
      finish(result = failure) {
        if (session.settled) return;
        session.settled = true;
        clearTimeout(timer);
        session.off.forEach((unsubscribe) => {
          try {
            unsubscribe();
          } catch {
            // 구독 하나를 풀지 못해도 나머지를 풀고 호출한 화면을 계속 진행한다.
          }
        });
        onDone?.();
        resolve(result);
      },
    };
    const timer = setTimeout(() => {
      if (!session.loaded) session.finish();
    }, loadTimeoutMs);
    try {
      connect(sdk, session).load();
    } catch {
      session.finish();
    }
  });
}

/** 전면 광고(SOMA-1085). 건너뛰기 시간은 AdMob의 「높은 참여도 광고」 설정에서 정한다. */
export function showInterstitial(
  unitId: string,
  nonPersonalized: boolean,
  loadTimeoutMs = 4000,
  hooks: AdWatchHooks = {},
): Promise<FullScreenResult> {
  let openedAt: number | null = null;
  let clicked = false;
  let leftApp = false;
  const done = () => hooks.onDone?.({ watchedMs: openedAt === null ? null : Date.now() - openedAt, clicked, leftApp });
  return showAd<FullScreenResult>(loadTimeoutMs, 'skipped', ({ InterstitialAd, AdEventType }, session) => {
    const ad = InterstitialAd.createForAdRequest(unitId, { requestNonPersonalizedAdsOnly: nonPersonalized });
    session.off.push(
      ad.addAdEventListener(AdEventType.LOADED, () => {
        if (session.settled) return;
        session.loaded = true;
        Promise.resolve(ad.show()).catch(() => session.finish());
      }),
      ad.addAdEventListener(AdEventType.OPENED, () => {
        if (session.settled || openedAt !== null) return;
        openedAt = Date.now();
        hooks.onOpened?.();
        if (Platform.OS !== 'ios') return;
        const sub = AppState.addEventListener('change', (next) => {
          if (next !== 'background' || clicked || leftApp || openedAt === null) return;
          leftApp = true;
          hooks.onLeftApp?.(Date.now() - openedAt);
        });
        session.off.push(() => sub?.remove());
      }),
      ad.addAdEventListener(AdEventType.CLICKED, () => { clicked = true; }),
      ad.addAdEventListener(AdEventType.CLOSED, () => session.finish('shown')),
      ad.addAdEventListener(AdEventType.ERROR, () => session.finish()),
    );
    return ad;
  }, done);
}

/** 보상형(SOMA-1067). 서버가 지급을 확인할 회원 id와 1회용 요청 id를 보낸다. */
export function showRewarded(
  unitId: string,
  nonPersonalized: boolean,
  verification: { userId: string; customData: string },
  loadTimeoutMs = 8000,
  hooks: {
    /** 광고를 띄우기 전에 확인창이 다 닫힐 때까지 기다린다. */
    beforeShow?: () => Promise<void>;
    onOpened?: () => void;
  } = {},
): Promise<RewardedResult> {
  return showAd<RewardedResult>(loadTimeoutMs, 'failed', ({ RewardedAd, RewardedAdEventType, AdEventType }, session) => {
    let earned = false;
    const ad = RewardedAd.createForAdRequest(unitId, {
      requestNonPersonalizedAdsOnly: nonPersonalized,
      serverSideVerificationOptions: { userId: verification.userId, customData: verification.customData },
    });
    session.off.push(
      ad.addAdEventListener(RewardedAdEventType.LOADED, () => {
        if (session.settled) return;
        session.loaded = true;
        Promise.resolve(hooks.beforeShow?.())
          .then(() => (session.settled ? undefined : ad.show()))
          .catch(() => session.finish());
      }),
      ad.addAdEventListener(RewardedAdEventType.EARNED_REWARD, () => { earned = true; }),
      ad.addAdEventListener(AdEventType.OPENED, () => hooks.onOpened?.()),
      ad.addAdEventListener(AdEventType.CLOSED, () => session.finish(earned ? 'earned' : 'closed')),
      ad.addAdEventListener(AdEventType.ERROR, () => session.finish()),
    );
    return ad;
  });
}

async function showIfDue(slot: FullScreenSlotKey, firstTime: ReturnType<typeof getFirstTimeState>): Promise<FullScreenResult> {
  if (showing || Platform.OS === 'web') return 'skipped';
  const unit = interstitialUnitFor(Platform.OS === 'ios' ? 'ios' : 'android', API_URL);
  if (!unit || !isAdMobReady()) return 'skipped';
  if (!fullScreenDue({ firstTime, lastShownAt, now: Date.now() })) return 'skipped';
  showing = true;
  try {
    const pick = await api.getAdSlot(slot).catch(() => null);
    if (pick?.kind !== 'NETWORK') return 'skipped';
    // 나이별 요청 설정(청소년이면 비맞춤)은 앱이 프로필을 받을 때마다 광고 모듈에 걸어 둔 값을 쓴다
    // 광고 뒤 이탈을 재려고 열림·보는 중 나감·닫힘을 남긴다(SOMA-1129). 열림만 있고 닫힘이 없으면 광고를 보다 앱을 끈 것이다.
    let watch: AdWatch = { watchedMs: null, clicked: false, leftApp: false };
    const result = await showInterstitial(unit, nonPersonalizedAdsOnly(), undefined, {
      onOpened: () => logEvent('ad_full_screen_opened', { slot }),
      onLeftApp: (watchedMs) => logEvent('ad_full_screen_left', { slot, watched_ms: watchedMs }),
      onDone: (done) => {
        watch = done;
      },
    });
    if (result === 'shown') {
      lastShownAt = Date.now();
      logEvent('ad_full_screen_shown', {
        slot,
        ...(watch.watchedMs != null ? { watched_ms: watch.watchedMs } : {}),
        clicked: watch.clicked,
        left_app: watch.leftApp,
      });
    }
    return result;
  } finally {
    showing = false;
  }
}

export function useFullScreenAd(): (slot: FullScreenSlotKey) => Promise<FullScreenResult> {
  const firstTimeAtStart = useRef(getFirstTimeState());
  return useCallback((slot: FullScreenSlotKey) => showIfDue(slot, firstTimeAtStart.current), []);
}

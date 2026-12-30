/**
 * AdMob SDK 초기화(SOMA-876). 네이티브 모듈은 development build 이상에만 있으므로 함수 안 require 로 가드한다.
 * iOS ATT 는 따로 묻지 않는다 — app/_layout 이 Meta SDK 초기화(ATT 요청 포함)를 끝낸 뒤 이 함수를 부른다.
 */
import { adRequestConfigFor, type AdRequestConfig } from './ads.ts';
import { createChangeListeners } from './home-changes.ts';

/** Expo Go와 네이티브 모듈이 없는 빌드에서도 광고 없이 앱이 계속 돈다. */
export function loadAdModule(): typeof import('react-native-google-mobile-ads') | null {
  try {
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    return require('react-native-google-mobile-ads');
  } catch {
    return null;
  }
}

let started: Promise<void> | null = null;

/**
 * AdMob 초기화가 끝났는가(실패·모듈 없음도 끝난 것으로 본다). 끝나기 전에 배너를 붙이면 앱을 켠 직후 첫 요청이 실패해
 * 칸이 접혔다가, 다시 그려질 때 광고가 들어오며 아래 카드를 밀어냈다(11/3 폰 QA). 광고 칸은 이 값이 true 가 된 뒤에 배너를 붙인다.
 */
let ready = false;
const { subscribe: subscribeAdMobReady, notify } = createChangeListeners();
export { subscribeAdMobReady };
export const isAdMobReady = () => ready;

/** 프로필을 받기 전 기본값 — 청소년 기준(G·미성년·비맞춤). */
let current: AdRequestConfig = adRequestConfigFor(null, '1970-01-01');

/** 지금 프로필 나이로 맞춤 광고를 끄는가(청소년·생년월일 모름이면 true). 전면 광고 요청 옵션에 쓴다. */
export function nonPersonalizedAdsOnly(): boolean {
  return current.requestNonPersonalizedAdsOnly;
}

function applyRequestConfiguration(mobileAds: { setRequestConfiguration: (c: object) => Promise<void> }) {
  return mobileAds.setRequestConfiguration({
    maxAdContentRating: current.maxAdContentRating,
    tagForUnderAgeOfConsent: current.tagForUnderAgeOfConsent,
    tagForChildDirectedTreatment: current.tagForChildDirectedTreatment,
  });
}

/**
 * 프로필(생년월일)이 바뀔 때마다 전역 요청 설정을 다시 건다. 초기화 전이면 초기화 때 현재 값으로 걸린다.
 * 로그아웃·계정 전환으로 프로필이 없어지면 청소년 기준으로 돌아간다.
 */
export async function setAdRequestConfig(next: AdRequestConfig): Promise<void> {
  current = next;
  if (!started) return;
  try {
    await started;
    const mobileAds = loadAdModule()?.default();
    if (mobileAds) await applyRequestConfiguration(mobileAds);
  } catch {
    // 네이티브 모듈 없음 — 무시
  }
}

export function initAdMob(): Promise<void> {
  if (started) return started;
  started = (async () => {
    try {
      const mobileAds = loadAdModule()?.default();
      if (!mobileAds) return;
      await applyRequestConfiguration(mobileAds);
      await mobileAds.initialize();
    } catch {
      // 네이티브 모듈 없음(Expo Go·웹·테스트) 또는 초기화 실패 — 광고 없이 앱은 그대로 돈다
    } finally {
      if (!ready) {
        ready = true;
        notify();
      }
    }
  })();
  return started;
}

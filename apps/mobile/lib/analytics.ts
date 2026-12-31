/**
 * 앱 계측의 단일 입구. 이벤트를 Firebase Analytics 와 PostHog(lib/posthog.ts)에 같이 보낸다.
 * Firebase 는 운영 API 빌드에서만 전송한다(SOMA-439). PostHog 는 거기에 동의 조건이 더 붙는다.
 *
 * 네이티브 모듈(@react-native-firebase/*)은 개발 빌드(EAS/expo run:android)에서만 존재하고,
 * google-services.json이 배치돼 초기화가 성공해야 실제로 이벤트가 전송된다.
 * Expo Go·웹·설정 파일 미배치 환경에서는 require/초기화가 실패하므로, 모든 API를
 * try/가드로 감싸 그런 환경에서는 조용히 no-op이 되게 한다(앱 크래시 방지).
 *
 * 이벤트 이름은 GA4 규칙: snake_case, 40자 이내. 커스텀 파라미터도 snake_case.
 *
 * iOS/Android 모두 Firebase 네이티브 모듈을 포함한다(2026-07-23부터). iOS 는 RNFB 27 부터 Firebase 를
 * Swift Package 로 받아 useFrameworks 를 dynamic 으로 둔다.
 * 네이티브 모듈이 없거나 초기화 실패한 환경(Expo Go·웹)은 아래 try 가드로 조용히 no-op이 된다.
 */
import { isProductionApiUrl } from './api-env.ts';
import { optionalSdk } from './optional-sdk.ts';
import { postHog } from './posthog.ts';

type Firebase = typeof import('@react-native-firebase/analytics');
type Analytics = { sdk: Firebase; instance: ReturnType<Firebase['getAnalytics']> };
type EventParams = Record<string, string | number | boolean>;

// undefined는 첫 호출 전, null은 운영 빌드가 아니거나 이미 초기화가 실패한 경우다.
let analytics: Analytics | null | undefined;
function getAnalytics() {
  if (analytics !== undefined) return analytics;
  analytics = null;
  if (!isProductionApiUrl(process.env.EXPO_PUBLIC_API_URL)) return null;
  analytics = optionalSdk(() => {
    // 예전 모듈은 getAnalytics 대신 default로 팩토리를 내보냈다.
    const sdk = require('@react-native-firebase/analytics') as Firebase & { default?: Firebase['getAnalytics'] };
    const factory = sdk.getAnalytics ?? sdk.default;
    const instance = factory();
    return instance ? { sdk, instance } : null;
  });
  return analytics;
}

async function logFirebaseEvent(name: string, params?: EventParams): Promise<void> {
  try {
    const client = getAnalytics();
    if (client) await client.sdk.logEvent(client.instance, name, params);
  } catch {
    // 계측 실패는 앱 흐름을 막지 않는다.
  }
}

/** 커스텀/표준 이벤트 로깅. 실패는 삼킨다(분석은 앱 흐름을 막지 않는다). */
export function logEvent(name: string, params?: EventParams): void {
  postHog.capture(name, params);
  void logFirebaseEvent(name, params);
}

/**
 * 화면 조회 이벤트. Firebase 에는 GA4 표준 'screen_view' 이벤트로, PostHog 에는 화면($screen)으로 보낸다.
 * (rnfirebase v22+에서 logScreenView는 deprecated — logEvent로 통합)
 */
export function logScreenView(screenName: string): void {
  postHog.screen(screenName);
  void logFirebaseEvent('screen_view', {
    screen_name: screenName,
    screen_class: screenName,
  });
}

/**
 * 가입을 마친 회원의 회사 내부 회원 식별 번호를 GA 사용자 ID와 PostHog identify 로 붙인다.
 * 로그아웃·탈퇴면 `null` 로 지운다(PostHog 는 reset).
 * 화면·동작 기록을 계정과 이어, 가입한 사람이 어느 화면에서 멈추는지 보기 위해서다(SOMA-588).
 * 이름·이메일·광고 정보는 보내지 않는다 — Airbridge 와 같은 내부 번호(me.id)만 쓴다.
 */
export async function setAnalyticsUserId(userId: string | null): Promise<void> {
  postHog.setUser(userId);
  const client = getAnalytics();
  if (!client) return;
  try {
    await client.sdk.setUserId(client.instance, userId);
  } catch {
    // 무시
  }
}

/**
 * PostHog 제품 계측. 이 파일 밖에서 `posthog.capture` 를 직접 부르지 않는다.
 *
 * GA4가 유입 채널을 잇는다면, 이쪽은 들어온 사람이 어디서 멈추는지를 본다.
 * 같은 화면 전환을 두 도구에 보내더라도 답하려는 질문이 달라서 둘 다 남긴다.
 *
 * 지켜야 하는 것 셋 — 하나라도 풀면 개인정보처리방침과 어긋난다:
 *
 * 1) **동의 전에는 SDK를 초기화하지 않는다.** 호출부가 게스트의 개인정보 동의를
 *    확인한 뒤 startPostHog를 부르고, SDK 코드도 그때 내려받는다. 그 전에 생긴 이벤트는
 *    쌓지 않고 버린다.
 *
 * 2) **autocapture 와 화면 녹화는 켜져 있고 입력값을 가리지 않는다.** 그래서 클릭한 요소의
 *    텍스트·입력값·화면 기록이 수탁사로 나간다. 무엇이 나가는지는 처리방침 6항과
 *    `ANALYTICS.md` §1(2)에 그대로 적혀 있다. SDK 가 스스로 싣는 주소는 나가기 직전에 씻는다(cleanEvent).
 *
 * 3) **속성은 아래 래퍼가 만든 화이트리스트만 보낸다.** 주소의 식별자나 사용자가 쓴 글을
 *    호출부에서 실수로 넘길 자리가 없도록 여기서 씻거나 정해 둔 값으로 바꾼다.
 */

import type { CapturedNetworkRequest, CaptureResult, PostHog } from "posthog-js";
import { scrubUrl } from "../observability/sentry-shared";
import { toTrackedQuery } from "./ga";

type EventProperties = Record<string, string | number | boolean>;
type TrackedEvent = { name: string; properties: EventProperties };

/** 경로의 식별자와 공개 포트폴리오의 이름을 가리고, 쿼리는 유입 값만 남긴다. */
function cleanUrl(url: string): string {
  const [beforeHash] = url.split("#");
  const query = beforeHash.indexOf("?");
  return scrubUrl(beforeHash) + (query < 0 ? "" : toTrackedQuery(beforeHash.slice(query)));
}

/**
 * 값에 든 주소를 모두 씻는다. 칸 이름을 하나씩 적지 않고 주소 모양으로 찾는다 — SDK 는 같은 주소를 `$current_url`·
 * `$referrer`·`$session_entry_url`·`$initial_current_url` 처럼 여러 칸에 싣고, 버전이 오르면 칸이 는다.
 */
function cleanValue(value: unknown, key = ""): unknown {
  if (typeof value === "string") {
    // 누른 요소들을 한 줄로 이은 값. 링크 주소가 따옴표 안에 있다.
    if (key === "$elements_chain") {
      return value.replace(/"((?:https?:\/\/|\/)(?:[^"\\]|\\.)*)"/g, (_, url: string) => `"${cleanUrl(url)}"`);
    }
    return /^(?:https?:\/\/|\/)/.test(value) ? cleanUrl(value) : value;
  }
  // 화면 녹화는 크고, 그 안의 주소는 cleanRecordedRequest 가 이미 씻었다.
  if (key === "$snapshot_data") return value;
  if (Array.isArray(value)) return value.map((item) => cleanValue(item));
  if (value !== null && typeof value === "object" && Object.getPrototypeOf(value) === Object.prototype) {
    return Object.fromEntries(Object.entries(value).map(([name, item]) => [name, cleanValue(item, name)]));
  }
  return value;
}

/** SDK 가 무엇을 보내든(페이지뷰·클릭·신원) 나가기 직전에 지난다. */
function cleanEvent(event: CaptureResult | null): CaptureResult | null {
  if (!event) return event;
  const cleaned = { ...event, properties: cleanValue(event.properties) as CaptureResult["properties"] };
  if (event.$set) cleaned.$set = cleanValue(event.$set) as CaptureResult["$set"];
  if (event.$set_once) cleaned.$set_once = cleanValue(event.$set_once) as CaptureResult["$set_once"];
  return cleaned;
}

/** 화면 녹화가 싣는 화면 주소와 요청 주소를 씻는다. 이 함수를 주면 SDK 가 요청 본문을 가리지 않으므로 본문은 아예 뺀다. */
function cleanRecordedRequest(request: CapturedNetworkRequest): CapturedNetworkRequest {
  return { ...request, name: request.name && cleanUrl(request.name), requestBody: undefined, responseBody: undefined };
}

/** init 까지 마친 SDK. 켜 달라는 요청이 오기 전에는 내려받지도 않는다. */
let sdk: PostHog | null = null;
// 켜기와 끄기마다 하나씩 올린다. SDK 를 받는 사이에 꺼졌거나 다시 켜졌으면 앞 요청은 손을 뗀다.
let turn = 0;
// 켜 달라고 한 뒤 SDK 를 받는 동안 생긴 이벤트. 켜지면 보내고, 그 전에 꺼지면 버린다. null 이면 받지 않는다.
let waiting: TrackedEvent[] | null = null;
// SDK는 한 번만 init하되, 게스트의 끝·재동의 요구 뒤에는 남아 있는 인스턴스로 이벤트를
// 보내지 않는다. 다시 동의 조건을 만족해 startPostHog가 불리면 같은 인스턴스를 켠다.
// `measuring` 은 우리가 직접 쏘는 이벤트만 막는다 — autocapture 와 화면 녹화는 SDK 가
// 스스로 보내므로 SDK 의 opt-out 으로 멈춘다.
let measuring = false;

/**
 * 이 호스트에서 PostHog를 켜도 되는지. 개발자 PC(localhost·사설 IP·`.local`)는 기본으로 끈다.
 *
 * 환경은 원래 키로 나눈다(ANALYTICS.md §1(4)). 그런데 2026-10-11 로컬 `localhost:3100` 에서
 * 운영 키로 띄운 테스트가 운영 프로젝트에 "업로드 실패" 6명으로 섞였다. 키를 잘못 넣어도
 * 운영 통계가 흐려지지 않도록 로컬 호스트만 막는다. dev.acttub.com 등 배포된 호스트는 그대로
 * 키로 가른다. 로컬에서 설치를 확인할 때는 `NEXT_PUBLIC_POSTHOG_LOCAL=1` 과 dev 프로젝트 키를 같이 넣는다.
 */
export function isPostHogHost(hostname: string, allowLocal?: string): boolean {
  if (allowLocal === "1") return true;
  const host = hostname.toLowerCase();
  if (host === "" || host === "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
    return false;
  }
  if (host === "[::1]" || host === "::1") return false;
  const v4 = host.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  if (v4) {
    const [a, b] = [Number(v4[1]), Number(v4[2])];
    if (a === 127 || a === 10 || a === 0) return false;
    if (a === 192 && b === 168) return false;
    if (a === 172 && b >= 16 && b <= 31) return false;
    if (a === 169 && b === 254) return false;
  }
  return true;
}

/**
 * PostHog를 켠다. 호출부가 게스트의 개인정보 동의를 확인한 뒤에만 부른다. userId 는 이메일·표시
 * 이름이 아니라 백엔드 내부 id다.
 *
 * 켜고 끄는 스위치는 프로젝트 키 하나다. 환경별로 다른 키를 넣어 프로젝트를 나눈다 —
 * `NEXT_PUBLIC_*`는 빌드 시점에 번들에 새겨지므로, 배포에서 키를 빼면 조용히 아무 일도
 * 일어나지 않는다. 그래서 없을 때 경고를 남긴다.
 */
export async function startPostHog(userId: string): Promise<void> {
  if (typeof window === "undefined") return;
  if (!isPostHogHost(window.location.hostname, process.env.NEXT_PUBLIC_POSTHOG_LOCAL)) return;
  const apiKey = process.env.NEXT_PUBLIC_POSTHOG_KEY ?? "";
  if (!apiKey) {
    console.warn("PostHog key missing — analytics disabled");
    return;
  }

  turn += 1;
  if (!sdk) {
    const asked = turn;
    waiting = [];
    let posthog: PostHog;
    try {
      ({ default: posthog } = await import("posthog-js"));
    } catch {
      // 못 받으면 계측 없이 지나간다. 다음에 켤 때 다시 받는다.
      if (asked === turn) waiting = null;
      return;
    }
    if (asked !== turn) return;
    sdk = posthog;
    sdk.init(apiKey, {
      api_host: "https://us.i.posthog.com",
      ui_host: "https://us.posthog.com",
      autocapture: true,
      before_send: cleanEvent,
      capture_pageview: "history_change",
      // 입력값을 가리지 않는다는 결정(ANALYTICS.md §1(2)). 비밀번호 칸은 SDK 가 늘 가린다.
      session_recording: { maskAllInputs: false, maskCapturedNetworkRequestFn: cleanRecordedRequest },
      // 쓰지 않는 기능은 끈다. 처리방침에 고지한 수집 경로가 아니다. 오류는 Sentry 가 맡는다.
      // advanced_disable_flags 는 켜지 않는다 — 녹화를 켜는 원격 설정까지 막힌다.
      disable_surveys: true,
      disable_product_tours: true,
      disable_conversations: true,
      advanced_disable_feature_flags: true,
      capture_exceptions: false,
      capture_heatmaps: false,
      capture_dead_clicks: false,
    });
  }
  // 신원을 먼저 맞추고 켠다. opt_in_capturing 은 그 자리에서 $pageview 를 보내므로, 거꾸로 하면
  // 새 게스트의 첫 페이지뷰가 앞 게스트에게 붙는다.
  identify(sdk, userId);
  // opt-out 은 localStorage 에 남아 새로고침 뒤의 init 도 꺼진 채로 시작한다. 기본 `$opt_in` 이벤트는 보내지 않는다.
  if (sdk.has_opted_out_capturing()) sdk.opt_in_capturing({ captureEventName: false });
  sdk.startSessionRecording();
  measuring = true;
  for (const event of waiting ?? []) sdk.capture(event.name, event.properties);
  waiting = null;
}

function identify(posthog: PostHog, userId: string): void {
  // 앞 게스트는 SDK 저장소에서 읽는다. 모듈 변수는 새로고침하면 비어 앞 게스트를 놓친다.
  const identified = posthog.get_property("$user_id");
  if (identified === userId) return;
  // 이 브라우저에서 다른 게스트가 시작됐다. 앞 게스트의 기기 식별과 잇지 않는다(device id 도 새로).
  if (identified) posthog.reset(true);
  posthog.identify(userId);
}

/**
 * 계측을 실제로 멈춘다(결정 I-6). 식별자만 지우는 것으로는 부족하다 — 이미 켜진 autocapture
 * 와 화면 녹화는 SDK 가 스스로 보낸다. opt-out 상태에서는 SDK 의 capture 가 이벤트를 버린다.
 * opt-out 만으로는 돌던 녹화기가 멈추지 않아 다시 켤 때 꺼진 동안의 화면이 올라가므로 녹화도 멈춘다.
 *
 * 기기 식별은 여기서 끊지 않는다. 탭이 다시 보일 때마다 확인하느라 잠깐 끄는 것까지 새
 * 기기로 세면 같은 게스트가 여럿으로 갈린다. 다른 게스트로 켜질 때 startPostHog 가 끊는다.
 */
export function stopPostHog(): void {
  turn += 1;
  waiting = null;
  if (sdk && measuring) {
    sdk.opt_out_capturing();
    sdk.stopSessionRecording();
  }
  measuring = false;
}

/** 동의·호스트 가드를 통과한 인스턴스에만 이벤트를 보낸다. */
function track(name: string, properties: EventProperties): void {
  if (sdk && measuring) sdk.capture(name, properties);
  else waiting?.push({ name, properties });
}

/**
 * 게스트의 기능별 동의 시트 제출. 계측은 개인정보 동의가 저장된 직후에 켜지므로 첫 시트의
 * `ok` 는 켜진 직후의 첫 이벤트다. 저장이 실패한 시트(`partial_fail`)는 계측이 아직 꺼져
 * 있으면 버려진다 — 소급 전송하지 않는다.
 */
export function trackConsentSubmitted(result: "ok" | "partial_fail"): void {
  track("consent_submitted", { result });
}

/** 화면 주소는 쿼리·해시를 버리고 경로 UUID를 가린 뒤에만 보낸다. */
export function trackScreenViewed(pathname: string): void {
  track("screen_viewed", { path: scrubUrl(pathname) });
}

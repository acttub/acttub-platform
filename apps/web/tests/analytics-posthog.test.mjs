import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";

import "./ts-module-loader.mjs";

import { sdk } from "./fixtures/posthog-js.mjs";

// SDK 자체의 네트워크·저장 동작이 아니라 우리 초기화 옵션과 payload만 본다. 모듈 경계에서
// SDK를 바꿔 끼우면 실제 코드가 무엇을 내보냈는지를 그대로 관찰할 수 있다.
registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier === "posthog-js") {
      return { url: new URL("./fixtures/posthog-js.mjs", import.meta.url).href, shortCircuit: true };
    }
    return nextResolve(specifier, context);
  },
});

const analytics = await import("../src/lib/analytics/posthog.ts");
const {
  isPostHogHost,
  startPostHog,
  stopPostHog,
  trackConsentSubmitted,
  trackScreenViewed,
} = analytics;

function withFakeWindow(hostname, run) {
  globalThis.window = { location: { hostname } };
  try {
    return run();
  } finally {
    delete globalThis.window;
  }
}

function callsOf(name) {
  return sdk.calls.filter(([method]) => method === name);
}

/** 이 함수 안에서 SDK 밖으로 나간 이벤트 이름만. */
async function deliveredDuring(run) {
  const before = sdk.delivered.length;
  await run();
  return sdk.delivered.slice(before).map(({ event }) => event);
}

// 이벤트마다 싣는 속성(정렬). 정본은 ANALYTICS.md §3 표이고, 아래 테스트가 표와 이 목록, 이 목록과 래퍼의 payload 를 견준다.
const ALLOWED_KEYS = {
  consent_submitted: ["result"],
  screen_viewed: ["path"],
};

// 키 하나가 운영 스위치다. 비어 있을 때 SDK가 이벤트를 내부 큐에 쌓는 것조차 막는다.
test("키가 없으면 init도 capture도 하지 않는다", () => {
  delete process.env.NEXT_PUBLIC_POSTHOG_KEY;
  withFakeWindow("acttub.com", () => {
    startPostHog("guest-1");
    trackScreenViewed("/home");
  });

  assert.equal(callsOf("init").length, 0);
  assert.equal(callsOf("capture").length, 0);
});

// 2026-10-11 개발자 PC(localhost:3100)에서 운영 키로 띄운 테스트가 운영 통계에 섞였다.
test("개발자 PC 호스트에서는 키가 있어도 init 하지 않는다", () => {
  process.env.NEXT_PUBLIC_POSTHOG_KEY = "test-key";
  const before = callsOf("init").length;
  for (const host of ["localhost", "127.0.0.1", "192.168.0.12", "10.0.0.5", "172.20.1.1", "my-mac.local"]) {
    withFakeWindow(host, () => startPostHog("guest-1"));
  }
  assert.equal(callsOf("init").length, before);
  delete process.env.NEXT_PUBLIC_POSTHOG_KEY;
});

test("배포 호스트는 켜고, 로컬은 NEXT_PUBLIC_POSTHOG_LOCAL=1 일 때만 켠다", () => {
  assert.equal(isPostHogHost("acttub.com"), true);
  assert.equal(isPostHogHost("dev.acttub.com"), true);
  assert.equal(isPostHogHost("172.32.0.1"), true);
  assert.equal(isPostHogHost("localhost"), false);
  assert.equal(isPostHogHost("localhost", "1"), true);
  assert.equal(isPostHogHost("192.168.0.12", "0"), false);
});

// opt-out 은 localStorage 에 남는다. 앞 페이지에서 끈 채 새로고침하면 SDK 는 꺼진 채 init 되므로,
// 켤 차례인 지금 풀지 않으면 동의한 게스트의 이벤트가 조용히 버려진다.
test("새로고침 뒤 opt-out 이 남아 있어도 켜면 opt-in 하고, $opt_in 이벤트는 보내지 않는다", async () => {
  process.env.NEXT_PUBLIC_POSTHOG_KEY = "test-key";
  sdk.optedOut = true;

  const delivered = await deliveredDuring(async () => {
    await withFakeWindow("acttub.com", () => startPostHog("guest-1"));
    trackScreenViewed("/home");
  });

  assert.deepEqual(delivered, ["$pageview", "screen_viewed"]);
  assert.deepEqual(callsOf("opt_in_capturing"), [["opt_in_capturing", { captureEventName: false }]]);
});

// 여러 번 불려도 SDK 인스턴스는 하나여야 device_id 와 세션이 갈라지지 않는다.
test("키가 있으면 계약된 옵션으로 한 번만 초기화하고 설치 확인용 이벤트는 보내지 않는다", async () => {
  const delivered = await deliveredDuring(async () => {
    await withFakeWindow("acttub.com", () => startPostHog("guest-1"));
  });

  assert.deepEqual(delivered, []);
  const { before_send: beforeSend, ...options } = sdk.config;
  const { maskCapturedNetworkRequestFn: maskRequest, ...recording } = options.session_recording;
  assert.equal(typeof beforeSend, "function");
  assert.deepEqual(maskRequest({ name: "https://acttub.com/v2/public/portfolios/kim?code=1", requestBody: "글", responseBody: "글" }), {
    name: "https://acttub.com/v2/public/portfolios/<slug>",
    requestBody: undefined,
    responseBody: undefined,
  });
  assert.deepEqual(callsOf("init").map(([name, key]) => [name, key, { ...options, session_recording: recording }]), [
    [
      "init",
      "test-key",
      {
        api_host: "https://us.i.posthog.com",
        ui_host: "https://us.posthog.com",
        autocapture: true,
        capture_pageview: "history_change",
        session_recording: { maskAllInputs: false },
        disable_surveys: true,
        disable_product_tours: true,
        disable_conversations: true,
        advanced_disable_feature_flags: true,
        capture_exceptions: false,
        capture_heatmaps: false,
        capture_dead_clicks: false,
      },
    ],
  ]);
});

test("screen_viewed는 쿼리·해시를 버리고 경로 UUID를 가린다", () => {
  const before = callsOf("capture").length;
  trackScreenViewed(
    "/practice/1b4e28ba-2fa1-11d2-883f-0016d3cca427?session=secret#note",
  );
  const screen = callsOf("capture").slice(before).find(([, event]) => event === "screen_viewed");

  assert.ok(screen);
  assert.deepEqual(screen[2], { path: "/practice/<id>" });
});

test("이벤트 래퍼는 계약 속성만 보낸다", () => {
  sdk.calls.length = 0;

  trackConsentSubmitted("ok");
  trackScreenViewed("/practice/1b4e28ba-2fa1-11d2-883f-0016d3cca427?query=secret");

  assert.deepEqual(
    Object.fromEntries(callsOf("capture").map(([, event, payload]) => [event, Object.keys(payload).sort()])),
    ALLOWED_KEYS,
  );
});

// 결정 I-6: 끈다는 것은 실제 중단이다. 식별자만 지우면 이미 켜진 autocapture 와 화면 녹화는
// SDK 가 스스로 계속 보낸다. opt-out 은 이벤트를 버리고, 돌던 녹화기는 따로 멈춰야 한다.
test("계측 I-6: stopPostHog 는 opt-out 하고 녹화를 멈추며 그 뒤의 이벤트를 보내지 않는다", async () => {
  await withFakeWindow("acttub.com", () => startPostHog("guest-1"));
  assert.equal(sdk.recording, true);

  const delivered = await deliveredDuring(() => {
    stopPostHog();
    stopPostHog();
    trackScreenViewed("/home");
  });

  assert.deepEqual(delivered, []);
  assert.equal(sdk.optedOut, true);
  assert.equal(sdk.recording, false);
});

async function startAs(start, userId) {
  sdk.delivered.length = 0;
  await withFakeWindow("acttub.com", () => start(userId));
  trackScreenViewed("/home");
  return sdk.delivered.map(({ event, distinctId, deviceId }) => ({ event, distinctId, deviceId }));
}

test("계측 I-6: 같은 게스트로 다시 켜면 기기 식별을 끊지 않고 녹화를 다시 켠다", async () => {
  const device = sdk.deviceId;

  assert.deepEqual(await startAs(startPostHog, "guest-1"), [
    { event: "$pageview", distinctId: "guest-1", deviceId: device },
    { event: "screen_viewed", distinctId: "guest-1", deviceId: device },
  ]);
  assert.equal(sdk.recording, true);
});

// opt_in 이 그 자리에서 $pageview 를 보내므로 신원을 먼저 바꾸지 않으면 그 페이지뷰가 앞 게스트에게 붙는다.
test("계측 I-6: 다른 게스트로 켜지면 첫 페이지뷰부터 새 게스트·새 기기 id 로 보낸다", async () => {
  const device = sdk.deviceId;
  stopPostHog();

  assert.deepEqual(await startAs(startPostHog, "guest-2"), [
    { event: "screen_viewed", distinctId: "guest-2", deviceId: device + 1 },
  ]);
});

// 새로고침하면 모듈은 처음부터지만 SDK 는 앞 게스트의 식별과 opt-out 을 저장소에 들고 있다.
test("계측 I-6: 새로고침 뒤 다른 게스트로 켜져도 새 기기 id 로 끊는다", async () => {
  const reloaded = await import("../src/lib/analytics/posthog.ts?reload-other-guest");
  sdk.optedOut = true;
  const device = sdk.deviceId;

  assert.deepEqual(await startAs(reloaded.startPostHog, "guest-3"), [
    { event: "screen_viewed", distinctId: "guest-3", deviceId: device + 1 },
  ]);
});

test("계측 I-6: 새로고침 뒤 같은 게스트로 켜지면 기기 식별을 끊지 않는다", async () => {
  const reloaded = await import("../src/lib/analytics/posthog.ts?reload-same-guest");
  sdk.optedOut = true;
  const device = sdk.deviceId;

  assert.deepEqual(await startAs(reloaded.startPostHog, "guest-3"), [
    { event: "$pageview", distinctId: "guest-3", deviceId: device },
    { event: "screen_viewed", distinctId: "guest-3", deviceId: device },
  ]);
});

// SDK 코드는 동의가 확인된 뒤에 내려받는다. 받는 데 걸리는 사이에도 이벤트와 끄기가 온다.
test("SDK 를 받는 동안 생긴 이벤트는 신원을 맞춘 뒤에 보낸다", async () => {
  const fresh = await import("../src/lib/analytics/posthog.ts?while-loading");
  sdk.optedOut = true;

  const delivered = await deliveredDuring(async () => {
    const starting = withFakeWindow("acttub.com", () => fresh.startPostHog("guest-3"));
    fresh.trackConsentSubmitted("ok");
    await starting;
    fresh.trackScreenViewed("/home");
  });

  assert.deepEqual(delivered, ["$pageview", "consent_submitted", "screen_viewed"]);
  assert.equal(sdk.delivered.at(-2).distinctId, "guest-3");
});

test("SDK 를 받는 사이에 꺼지면 켜지 않고, 그동안의 이벤트도 버린다", async () => {
  const fresh = await import("../src/lib/analytics/posthog.ts?stopped-while-loading");
  sdk.calls.length = 0;

  const stopped = withFakeWindow("acttub.com", () => fresh.startPostHog("guest-3"));
  fresh.trackConsentSubmitted("ok");
  fresh.stopPostHog();
  fresh.trackScreenViewed("/home");
  await stopped;
  assert.deepEqual(sdk.calls, []);

  // 받는 사이에 껐다가 다른 게스트로 켜면 나중 것만 남는다.
  const first = withFakeWindow("acttub.com", () => fresh.startPostHog("guest-3"));
  fresh.stopPostHog();
  const second = withFakeWindow("acttub.com", () => fresh.startPostHog("guest-4"));
  await Promise.all([first, second]);
  assert.equal(callsOf("init").length, 1);
  assert.deepEqual(callsOf("identify"), [["identify", "guest-4"]]);
});

/** ANALYTICS.md 「3. 이벤트 사전」 표의 이벤트 → 속성(정렬). 속성 칸의 쉼표로 나눈 조각마다 맨 앞 `이름`이 속성이다. */
function documentedEvents() {
  const doc = readFileSync(new URL("../ANALYTICS.md", import.meta.url), "utf8");
  const section = doc.slice(doc.indexOf("## 3. 이벤트 사전"), doc.indexOf("## 4. "));
  const events = {};
  for (const line of section.split("\n")) {
    const cells = line.split(/(?<!\\)\|/).slice(1, -1).map((cell) => cell.trim());
    const event = cells[0]?.match(/^`([a-z_]+)`$/)?.[1];
    if (!event) continue;
    events[event] = cells[2] === "없음"
      ? []
      : cells[2].split(", ").map((part) => part.match(/^`([a-z_]+)`/)?.[1]).filter(Boolean).sort();
  }
  return events;
}

test("ANALYTICS.md §3 표의 이벤트·속성이 계약 목록과 같다 — 이벤트나 속성을 바꾸면 표도 고친다", () => {
  const documented = documentedEvents();
  assert.deepEqual(documented, ALLOWED_KEYS);
});

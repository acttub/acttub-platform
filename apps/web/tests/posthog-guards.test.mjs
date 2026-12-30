// PostHog 래퍼의 나머지 갈래(ANALYTICS.md §1). 켜기 전에는 아무것도 보내지 않고, 개발자 PC
// 호스트에서는 켜지 않는다.
// 초기화 옵션과 이벤트의 속성 목록은 analytics-posthog.test.mjs 가 본다.
import assert from "node:assert/strict";
import { registerHooks } from "node:module";
import { test } from "node:test";

import "./ts-module-loader.mjs";

import { sdk } from "./fixtures/posthog-js.mjs";

let sdkRequests = 0;
registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier === "posthog-js") {
      sdkRequests += 1;
      return { url: new URL("./fixtures/posthog-js.mjs", import.meta.url).href, shortCircuit: true };
    }
    return nextResolve(specifier, context);
  },
});

const {
  isPostHogHost,
  startPostHog,
  trackScreenViewed,
} = await import("../src/lib/analytics/posthog.ts");

function withHost(hostname, run) {
  globalThis.window = { location: { hostname } };
  try {
    return run();
  } finally {
    delete globalThis.window;
  }
}

// 이 파일의 테스트는 차례로 이어진다. 모듈의 "켜졌다" 상태는 프로세스에 하나다.

test("켜기 전에는 SDK 를 받지 않고, 우리가 직접 쏘는 이벤트도 버린다", () => {
  trackScreenViewed("/home");

  assert.equal(sdkRequests, 0);
  assert.deepEqual(sdk.calls, []);
});

test("정적 프리렌더(window 없음)에서는 키가 있어도 켜지 않는다", () => {
  process.env.NEXT_PUBLIC_POSTHOG_KEY = "test-key";
  delete globalThis.window;

  startPostHog("guest-1");

  assert.deepEqual(sdk.calls, []);
});

test("배포 호스트에서 키가 비어 있으면 켜지 않고 그 사실을 경고로 남긴다", (t) => {
  process.env.NEXT_PUBLIC_POSTHOG_KEY = "";
  const warn = t.mock.method(console, "warn", () => undefined);

  withHost("acttub.com", () => startPostHog("guest-1"));

  assert.deepEqual(warn.mock.calls.map((call) => call.arguments), [
    ["PostHog key missing — analytics disabled"],
  ]);
  assert.deepEqual(sdk.calls, []);
});

test("개발자 PC 로 보이는 호스트(루프백·사설·링크 로컬·.local·IPv6 루프백)는 막고 나머지는 연다", () => {
  const blocked = [
    "",
    "LOCALHOST",
    "app.localhost",
    "studio.local",
    "[::1]",
    "::1",
    "0.0.0.0",
    "127.0.0.1",
    "10.1.2.3",
    "192.168.1.20",
    "172.16.0.1",
    "172.31.255.255",
    "169.254.10.10",
  ];
  const allowed = [
    "acttub.com",
    "dev.acttub.com",
    "172.15.0.1",
    "172.32.0.1",
    "192.169.0.1",
    "169.253.0.1",
    "8.8.8.8",
    "1.2.3",
  ];

  assert.deepEqual(blocked.filter((host) => isPostHogHost(host)), []);
  assert.deepEqual(allowed.filter((host) => !isPostHogHost(host)), []);
  assert.equal(isPostHogHost("127.0.0.1", "1"), true);
});

test("이미 같은 게스트로 식별된 SDK 를 켤 때는 신원을 다시 보내지 않고, opt-out 이 없으면 opt-in 도 하지 않는다", async () => {
  process.env.NEXT_PUBLIC_POSTHOG_KEY = "test-key";
  sdk.distinctId = "guest-1";
  sdk.optedOut = false;

  await withHost("acttub.com", () => startPostHog("guest-1"));

  assert.equal(sdkRequests, 1);
  assert.deepEqual(
    sdk.calls.map(([method]) => method),
    ["init", "startSessionRecording"],
  );
});

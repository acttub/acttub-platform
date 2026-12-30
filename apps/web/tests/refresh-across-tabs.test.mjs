// 토큰 갱신이 탭 사이에서 겹칠 때. 공용 클라이언트를 거친 기본 흐름은 v2-guest-session·v2-refresh 가 본다.
import assert from "node:assert/strict";
import { afterEach, beforeEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { window } from "./dom-setup.mjs";
import { openIn } from "./fixtures/fresh-document.mjs";

process.env.NEXT_PUBLIC_API_BASE_URL = "";

const { refreshAccessToken } = await import("../src/lib/auth/refresh.ts");
const { onGuestEnded } = await import("../src/lib/auth/session-events.ts");
const { clearTokens, getAccessToken, getRefreshToken, setTokens } = await import("../src/lib/auth/token-store.ts");

const originalFetch = globalThis.fetch;
const navigatorDescriptor = Object.getOwnPropertyDescriptor(globalThis, "navigator");

function setNavigator(value) {
  Object.defineProperty(globalThis, "navigator", { value, configurable: true, writable: true });
}

let events;
let stopListening;
beforeEach(() => {
  clearTokens();
  events = [];
  stopListening = onGuestEnded(() => events.push("guest-ended"));
});

afterEach(() => {
  stopListening();
  globalThis.fetch = originalFetch;
  Object.defineProperty(globalThis, "navigator", navigatorDescriptor);
  clearTokens();
});

function recordFetch(handler) {
  const calls = [];
  globalThis.fetch = async (url, options) => {
    calls.push({ route: `${options.method} ${String(url)}`, body: options.body });
    return handler(calls.length);
  };
  return calls;
}

const json = (payload, status = 200) =>
  new Response(JSON.stringify(payload), { status, headers: { "Content-Type": "application/json" } });

for (const [label, value] of [
  ["navigator 가 없는", undefined],
  ["Web Locks 가 없는", {}],
]) {
  test(`${label} 브라우저에서도 갱신한 토큰을 저장해 돌려준다`, async () => {
    setNavigator(value);
    setTokens({ access_token: "old-access", refresh_token: "old-refresh" });
    const calls = recordFetch(() => json({ access_token: "new-access", refresh_token: "new-refresh" }));

    const access = await refreshAccessToken("old-access");

    assert.equal(access, "new-access");
    assert.equal(getRefreshToken(), "new-refresh");
    assert.deepEqual(calls, [
      { route: "POST /v2/auth/refresh", body: JSON.stringify({ refresh_token: "old-refresh" }) },
    ]);
  });
}

test("갱신할 리프레시 토큰이 없으면 서버에 가지 않고 게스트를 끝낸다", async () => {
  const calls = recordFetch(() => json({}));

  const access = await refreshAccessToken();

  assert.equal(access, null);
  assert.deepEqual(calls, []);
  assert.deepEqual(events, ["guest-ended"]);
});

test("갱신 응답이 오기 전에 다른 탭이 토큰을 돌렸으면 늦은 응답으로 덮지 않고 그 탭의 토큰을 쓴다", async () => {
  setTokens({ access_token: "old-access", refresh_token: "old-refresh" });
  recordFetch(() => {
    setTokens({ access_token: "other-tab-access", refresh_token: "other-tab-refresh" });
    return json({ access_token: "late-access", refresh_token: "late-refresh" });
  });

  const access = await refreshAccessToken("old-access");

  assert.equal(access, "other-tab-access");
  assert.equal(getAccessToken(), "other-tab-access");
  assert.equal(getRefreshToken(), "other-tab-refresh");
});

test("갱신 응답이 오기 전에 게스트가 끝났으면 늦은 응답으로 되살리지 않는다", async () => {
  setTokens({ access_token: "old-access", refresh_token: "old-refresh" });
  recordFetch(() => {
    clearTokens();
    return json({ access_token: "late-access", refresh_token: "late-refresh" });
  });

  const access = await refreshAccessToken("old-access");

  assert.equal(access, null);
  assert.equal(getRefreshToken(), null);
});

test("다른 탭이 방금 바꾼 토큰은 storage 이벤트가 오기 전에도 쓴다 — 이미 쓴 리프레시 토큰을 보내지 않는다", async () => {
  const otherTab = await openIn("other", "lib/auth/token-store.ts");
  setTokens({ access_token: "old-access", refresh_token: "old-refresh" });
  // jsdom 은 같은 창에 storage 이벤트를 보내지 않는다. 이벤트가 아직 오지 않은 이 탭과 같다.
  otherTab.setTokens({ access_token: "other-tab-access", refresh_token: "other-tab-refresh" });
  const calls = recordFetch(() => json({ detail: "invalid_refresh_token" }, 401));

  const access = await refreshAccessToken("old-access");

  assert.equal(access, "other-tab-access");
  assert.equal(getRefreshToken(), "other-tab-refresh");
  assert.deepEqual(calls, []);
});

test("다른 탭에서 로그아웃하면 이벤트가 오기 전에도 이 탭의 토큰이 살아 있지 않다", async () => {
  const otherTab = await openIn("other", "lib/auth/token-store.ts");
  setTokens({ access_token: "old-access", refresh_token: "old-refresh" });

  otherTab.clearTokens();

  assert.equal(getAccessToken(), null);
  assert.equal(getRefreshToken(), null);
});

test("저장소를 막은 브라우저에서도 이 문서가 열려 있는 동안은 로그인된다", async () => {
  const blocked = {
    get: () => {
      throw new window.DOMException("denied", "SecurityError");
    },
    configurable: true,
  };
  const target = Object.create(window);
  Object.defineProperty(target, "localStorage", blocked);
  target.addEventListener = window.addEventListener.bind(window);
  target.dispatchEvent = window.dispatchEvent.bind(window);
  globalThis.window = target;
  try {
    const store = await openIn("blocked", "lib/auth/token-store.ts");
    store.setMemberTokens(
      { access_token: "member-access", refresh_token: "member-refresh" },
      { id: "member-1", email: null, status: "active" },
      "google",
    );

    assert.equal(store.getAccessToken(), "member-access");
    assert.equal(store.isMemberSession(), true);
    store.clearTokens();
    assert.equal(store.isMemberSession(), false);
  } finally {
    globalThis.window = window;
  }
});

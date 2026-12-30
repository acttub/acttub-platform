import assert from "node:assert/strict";
import { afterEach, beforeEach, test } from "node:test";

import "./ts-module-loader.mjs";

process.env.NEXT_PUBLIC_API_BASE_URL = "";

const { apiFetch } = await import("../src/lib/api/v2/client.ts");
const { listConsentDocuments } = await import("../src/lib/api/v2/consents.ts");
const { refreshAccessToken } = await import("../src/lib/auth/refresh.ts");
const {
  clearTokens,
  getAccessToken,
  getRefreshToken,
  hasGuestSession,
  setTokens,
  subscribeAuthChange,
} = await import("../src/lib/auth/token-store.ts");

const originalFetch = globalThis.fetch;

function jsonResponse(payload, status = 200) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

/** 부른 순서대로 `METHOD 경로`를 적어 두는 가짜 서버. */
function recordFetch(handler) {
  const calls = [];
  globalThis.fetch = async (url, options = {}) => {
    const call = {
      route: `${options.method ?? "GET"} ${String(url)}`,
      headers: new Headers(options.headers),
      body: options.body,
    };
    calls.push(call);
    return handler(call, calls);
  };
  return calls;
}

beforeEach(() => {
  clearTokens();
});

afterEach(() => {
  globalThis.fetch = originalFetch;
  clearTokens();
});

test("account.guest: 동의 문서 같은 공개 조회는 게스트를 만들지 않는다", async () => {
  const calls = recordFetch(() => jsonResponse({ documents: [] }));

  await listConsentDocuments();

  assert.deepEqual(calls.map((call) => call.route), ["GET /v2/consents/documents"]);
  assert.equal(calls[0].headers.has("Authorization"), false);
  assert.equal(hasGuestSession(), false);
});

test("account.guest: 토큰 없이 보호 기능을 부르면 조회든 쓰기든 게스트를 만들지 않고 서버에 가지 않는다", async () => {
  const calls = recordFetch(() => jsonResponse({ sessions: [] }));

  for (const options of [undefined, { method: "POST", body: {} }]) {
    await assert.rejects(
      apiFetch("/v2/practices", options),
      (error) => error?.status === 401 && error?.code === "guest_session_required",
    );
  }

  assert.deepEqual(calls, []);
  assert.equal(hasGuestSession(), false);
});

test("account.guest: 갱신이 401이면 조회든 쓰기든 새 게스트를 만들지 않고 세션이 끝났다고 알린다", async () => {
  setTokens({ access_token: "guest-access-old", refresh_token: "guest-refresh-old" });
  const calls = recordFetch((call) =>
    call.route === "POST /v2/auth/refresh"
      ? jsonResponse({ detail: "invalid_refresh_token" }, 401)
      : jsonResponse({ detail: "invalid or missing access token" }, 401),
  );
  const events = [];
  // 알림을 듣는 창. 저장소가 없으니 토큰은 하던 대로 메모리에 있다.
  globalThis.window = new EventTarget();
  const unsubscribe = subscribeAuthChange(() => events.push("guest-ended"));

  try {
    await assert.rejects(
      apiFetch("/v2/practices"),
      (error) => error?.status === 401,
    );

    assert.deepEqual(calls.map((call) => call.route), [
      "GET /v2/practices",
      "POST /v2/auth/refresh",
    ]);
    assert.equal(getAccessToken(), null);
    assert.equal(getRefreshToken(), null);
    assert.deepEqual(events, ["guest-ended"]);
  } finally {
    unsubscribe();
    delete globalThis.window;
  }
});

test("account.guest: 갱신 요청이 네트워크 오류로 실패하면 게스트 토큰을 지우지 않는다", async () => {
  setTokens({ access_token: "guest-access-old", refresh_token: "guest-refresh-old" });
  globalThis.fetch = async () => {
    throw new TypeError("fetch failed");
  };

  await assert.rejects(refreshAccessToken(), (error) => error?.name === "NetworkError");

  assert.equal(getRefreshToken(), "guest-refresh-old");
});

test("공통 규칙: 보호 요청·공개 요청·갱신 모두 X-Acttub-Client가 web/0.1.0이다", async () => {
  setTokens({ access_token: "guest-access-old", refresh_token: "guest-refresh-old" });
  const calls = recordFetch((call) => {
    if (call.route === "POST /v2/auth/refresh") {
      return jsonResponse({
        access_token: "guest-access-new",
        refresh_token: "guest-refresh-new",
        token_type: "bearer",
        expires_in: 1800,
      });
    }
    if (call.route === "GET /v2/practices") {
      return call.headers.get("Authorization") === "Bearer guest-access-new"
        ? jsonResponse({ sessions: [] })
        : jsonResponse({ detail: "invalid or missing access token" }, 401);
    }
    return jsonResponse({ ok: true });
  });

  await apiFetch("/v2/practices");
  await apiFetch("/v2/admissions", { auth: false });

  assert.deepEqual(calls.map((call) => call.route), [
    "GET /v2/practices",
    "POST /v2/auth/refresh",
    "GET /v2/practices",
    "GET /v2/admissions",
  ]);
  for (const call of calls) {
    assert.equal(call.headers.get("X-Acttub-Client"), "web/0.1.0", call.route);
    assert.equal(call.headers.has("X-Acttub-Consent-Entry"), false, call.route);
  }
});

test("account.withdraw: 403 account_deactivated면 조회든 쓰기든 토큰만 지우고 새 게스트를 만들지 않는다", async () => {
  setTokens({ access_token: "guest-access-old", refresh_token: "guest-refresh-old" });
  const calls = recordFetch(() =>
    jsonResponse({ detail: "account_deactivated" }, 403),
  );

  await assert.rejects(
    apiFetch("/v2/practices"),
    (error) => error?.status === 403 && error?.code === "account_deactivated",
  );

  assert.deepEqual(calls.map((call) => call.route), ["GET /v2/practices"]);
  assert.equal(hasGuestSession(), false);
});

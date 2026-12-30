// 광고로 들어와 가입한 사람의 출처(account.login). 처음 연 주소의 utm 값이 가입 요청 하나에 함께 실린다.
// 구글은 같은 문서에서 끝나고, 네이버는 사이트를 나갔다가 새 문서로 돌아온다.
import assert from "node:assert/strict";
import { afterEach, beforeEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react, window } from "./dom-setup.mjs";
import "./fixtures/query-scheduler.mjs";
import "./fixtures/features-next-shims.mjs";
import { openIn } from "./fixtures/fresh-document.mjs";

process.env.NEXT_PUBLIC_API_BASE_URL = "";

const { cleanup, fireEvent, render, screen } = await import("@testing-library/react");

const originalFetch = globalThis.fetch;
const DOCUMENTS = ["terms", "privacy"].map((type) => ({
  id: `${type}-document`,
  type,
  version: "v1",
  title: type,
  body: "전문",
  required: true,
  published_at: "2026-10-01T00:00:00Z",
}));

const json = (payload, status = 200) =>
  new Response(JSON.stringify(payload), { status, headers: { "Content-Type": "application/json" } });

let calls;
beforeEach(() => {
  window.localStorage.clear();
  window.sessionStorage.clear();
  calls = [];
  globalThis.fetch = async (url, options = {}) => {
    const route = `${options.method ?? "GET"} ${String(url)}`;
    calls.push({ route, body: options.body && JSON.parse(options.body) });
    if (route === "GET /v2/auth/providers") return json({ providers: ["google", "naver"] });
    if (route === "POST /v2/auth/login") {
      return json({ result: "signup_required", signup_token: "signup-1", expires_in: 600, documents: DOCUMENTS });
    }
    if (route === "POST /v2/auth/signup") return json({ access_token: "member-access", refresh_token: "member-refresh" });
    if (route === "GET /v2/me") return json({ id: "member-1", email: null, status: "active", profile: null });
    return json({ detail: "not_found" }, 404);
  };
});

afterEach(() => {
  cleanup();
  delete window.google;
  globalThis.fetch = originalFetch;
});

async function act(run) {
  await react.act(async () => {
    run();
    for (let i = 0; i < 8; i += 1) await new Promise((resolve) => setImmediate(resolve));
  });
}

async function agreeAndSignUp() {
  await act(() => fireEvent.click(screen.getByRole("checkbox", { name: /모두 동의하기/ })));
  await act(() => fireEvent.click(screen.getByRole("button", { name: "동의하고 가입하기" })));
  assert.ok(screen.getByText("가입이 끝났어요"));
  return calls.filter((call) => call.route === "POST /v2/auth/signup").map((call) => call.body);
}

/** 구글 버튼을 누른 사람. 구글이 준 토큰으로 콜백을 부른다. */
async function signUpWithGoogle(doc) {
  let onCredential;
  window.google = {
    accounts: { id: { initialize: (options) => (onCredential = options.callback), renderButton() {} } },
  };
  const { AuthFlow } = await openIn(doc, "features/auth/auth-flow.tsx");
  await act(() => render(react.createElement(AuthFlow, { mode: "signup" })));
  await act(() => onCredential({ credential: "google-id-token" }));
  return agreeAndSignUp();
}

test("광고 주소로 들어와 구글로 가입하면 가입 요청 하나에 utm 이 실린다", async () => {
  const { captureSignupUtm } = await openIn("google", "lib/analytics/signup-utm.ts");
  captureSignupUtm("?utm_source=instagram&utm_medium=paid_social&utm_campaign=dec&fbclid=secret&utm_id=7");
  // 사이트 안에서 옮겨 다닌 주소는 처음 들어온 주소를 덮지 않는다.
  captureSignupUtm("?next=/account");
  captureSignupUtm("?utm_source=naver");

  const signups = await signUpWithGoogle("google");

  assert.equal(signups.length, 1);
  assert.deepEqual(signups[0].utm, { source: "instagram", medium: "paid_social", campaign: "dec" });
  assert.deepEqual(calls.filter((call) => /attribution/.test(call.route)), []);
  // 가입할 때까지 브라우저 저장소에 남기지 않는다.
  assert.equal(JSON.stringify({ ...window.localStorage, ...window.sessionStorage }).includes("instagram"), false);
});

test("표시 없는 방문이면 가입 요청에 utm 칸이 없다", async () => {
  const { captureSignupUtm } = await openIn("plain", "lib/analytics/signup-utm.ts");
  // utm_source 가 없거나 값의 모양이 틀리면 출처로 보지 않는다.
  captureSignupUtm("?utm_medium=cpc&utm_source=%EA%B4%91%EA%B3%A0");

  const signups = await signUpWithGoogle("plain");

  assert.equal(signups.length, 1);
  assert.equal("utm" in signups[0], false);
});

test("네이버에 다녀와 새 문서에서 가입해도 utm 이 실리고, 이 탭에 두었던 값은 지워진다", async () => {
  const { captureSignupUtm } = await openIn("leaving", "lib/analytics/signup-utm.ts");
  captureSignupUtm("?utm_source=naver_blog&utm_content=a.1");
  const { naverAuthorizeUrl } = await openIn("leaving", "features/auth/login-providers.ts");
  const state = new URL(await naverAuthorizeUrl(window.location.origin)).searchParams.get("state");

  window.history.replaceState(null, "", `/auth/naver/web?code=naver-code&state=${state}`);
  try {
    // 돌아온 주소에는 utm 이 없고, 새 문서라 메모리도 비어 있다.
    const back = await openIn("back", "lib/analytics/signup-utm.ts");
    back.captureSignupUtm(window.location.search);
    assert.equal(back.signupUtm(), null);

    const { AuthFlow } = await openIn("back", "features/auth/auth-flow.tsx");
    await act(() => render(react.createElement(AuthFlow, { mode: "login", naverCallback: true })));
    assert.equal(window.sessionStorage.length, 0);
    const signups = await agreeAndSignUp();

    assert.equal(signups.length, 1);
    assert.deepEqual(signups[0].utm, { source: "naver_blog", content: "a.1" });
  } finally {
    window.history.replaceState(null, "", "/");
  }
});

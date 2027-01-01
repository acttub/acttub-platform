// 웹 카카오 로그인(account.login, SOMA-1448): 제공자 목록과 배치, 인가 주소, 돌아온 주소의 처리.
// 카카오는 네이버와 같은 code + PKCE(S256) 흐름이고 서버가 코드를 교환한다. 두 제공자의 pending 값은 섞이지 않는다.
import assert from "node:assert/strict";
import { afterEach, beforeEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react, window } from "./dom-setup.mjs";
import "./fixtures/query-scheduler.mjs";
import { navigation, resetNavigation } from "./fixtures/features-next-shims.mjs";

process.env.NEXT_PUBLIC_API_BASE_URL = "";
process.env.NEXT_PUBLIC_KAKAO_CLIENT_ID = "kakao-rest-key";
process.env.NEXT_PUBLIC_NAVER_CLIENT_ID = "naver-client";

const { cleanup, fireEvent, render, screen } = await import("@testing-library/react");
const providers = await import("../src/features/auth/login-providers.ts");
const { AuthFlow } = await import("../src/features/auth/auth-flow.tsx");
const kakaoPage = await import("../src/app/auth/kakao/web/page.tsx");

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
let serverProviders;
beforeEach(() => {
  window.localStorage.clear();
  window.sessionStorage.clear();
  resetNavigation();
  calls = [];
  serverProviders = ["google", "apple", "kakao", "naver"];
  window.google = { accounts: { id: { initialize() {}, renderButton() {} } } };
  globalThis.fetch = async (url, options = {}) => {
    const route = `${options.method ?? "GET"} ${String(url)}`;
    calls.push({ route, body: options.body && JSON.parse(options.body) });
    if (route === "GET /v2/auth/providers") return json({ providers: serverProviders });
    if (route === "POST /v2/auth/login") {
      return json({ result: "signup_required", signup_token: "signup-1", expires_in: 600, documents: DOCUMENTS });
    }
    return json({ detail: "not_found" }, 404);
  };
});

afterEach(() => {
  cleanup();
  delete window.google;
  globalThis.fetch = originalFetch;
  window.history.replaceState(null, "", "/");
});

async function settle(run) {
  await react.act(async () => {
    await run?.();
    for (let i = 0; i < 8; i += 1) await new Promise((resolve) => setImmediate(resolve));
  });
}

const logins = () => calls.filter((call) => call.route === "POST /v2/auth/login");

test("제공자 목록: 카카오는 공개 키가 있고 서버가 켰을 때만 나오고, 있으면 맨 앞이다", () => {
  const { webProviders } = providers;
  const env = { google: "g", naver: "n", kakao: "k" };

  assert.deepEqual(webProviders(["google", "apple", "kakao", "naver"], env), ["kakao", "google", "naver"]);
  assert.deepEqual(webProviders(["google", "naver"], env), ["google", "naver"], "서버가 켜지 않았으면 키가 있어도 없다");
  assert.deepEqual(webProviders(["google", "kakao", "naver"], { ...env, kakao: "" }), ["google", "naver"], "키가 없으면 없다");
  assert.deepEqual(webProviders(["kakao"], env), ["kakao"]);
  assert.deepEqual(webProviders(["google", "apple"], env), ["google"], "애플은 웹에 없다");
});

test("버튼 배치: 카카오가 없으면 예전 그대로, 있으면 둘일 때는 접지 않고 셋 이상이면 카카오·구글만 보인다", () => {
  const { providerLayout } = providers;

  assert.deepEqual(providerLayout(["google", "naver"]), { shown: ["google"], folded: ["naver"] });
  assert.deepEqual(providerLayout(["google"]), { shown: ["google"], folded: [] });
  assert.deepEqual(providerLayout([]), { shown: [], folded: [] });
  assert.deepEqual(providerLayout(["kakao", "google"]), { shown: ["kakao", "google"], folded: [] });
  assert.deepEqual(providerLayout(["kakao", "naver"]), { shown: ["kakao", "naver"], folded: [] });
  assert.deepEqual(providerLayout(["kakao", "google", "naver"]), { shown: ["kakao", "google"], folded: ["naver"] });
});

test("인가 주소: 카카오 인가 엔드포인트에 code·PKCE S256·state 를 싣고, 웹 전용 콜백으로 돌아오며, scope 는 보내지 않는다", async () => {
  const url = new URL(await providers.kakaoAuthorizeUrl("https://acttub.com"));

  assert.equal(`${url.origin}${url.pathname}`, "https://kauth.kakao.com/oauth/authorize");
  assert.equal(url.searchParams.get("response_type"), "code");
  assert.equal(url.searchParams.get("client_id"), "kakao-rest-key");
  assert.equal(url.searchParams.get("redirect_uri"), "https://acttub.com/auth/kakao/web");
  assert.equal(url.searchParams.get("code_challenge_method"), "S256");
  assert.match(url.searchParams.get("code_challenge"), /^[\w-]{43}$/);
  assert.ok(url.searchParams.get("state"));
  // scope 를 적으면 카카오는 그 항목만 동의받는다. 콘솔의 동의항목과 OpenID Connect 설정을 따르게 둔다(앱 로그인과 같다).
  assert.equal(url.searchParams.has("scope"), false);
  // 네이버는 OIDC 경로라 scope=openid 가 그대로 있다.
  const naver = new URL(await providers.naverAuthorizeUrl("https://acttub.com"));
  assert.equal(naver.searchParams.get("scope"), "openid");
  assert.equal(naver.searchParams.get("redirect_uri"), "https://acttub.com/auth/naver/web");
});

test("돌아온 주소: state 가 맞으면 서버가 교환할 값을 담은 로그인 요청이고, 나갈 때 둔 값은 지워진다", async () => {
  const url = new URL(await providers.kakaoAuthorizeUrl("https://acttub.com"));
  const state = url.searchParams.get("state");
  const pending = JSON.parse(window.sessionStorage.getItem("acttub.web.kakao_pending"));
  assert.equal(pending.redirectUri, "https://acttub.com/auth/kakao/web");

  const input = providers.takeKakaoLogin(`?code=kakao-code&state=${state}`);

  assert.deepEqual(input, {
    provider: "kakao",
    authorization_code: "kakao-code",
    code_verifier: pending.verifier,
    redirect_uri: "https://acttub.com/auth/kakao/web",
    state,
  });
  assert.equal(window.sessionStorage.getItem("acttub.web.kakao_pending"), null);
});

test("돌아온 주소: state 가 다르거나 없거나 나간 적이 없으면 로그인 요청을 만들지 않는다", async () => {
  await providers.kakaoAuthorizeUrl("https://acttub.com");
  assert.equal(providers.takeKakaoLogin("?code=c&state=forged"), "로그인 정보가 맞지 않아요. 다시 시도해 주세요.");

  await providers.kakaoAuthorizeUrl("https://acttub.com");
  assert.equal(providers.takeKakaoLogin("?code=c"), "로그인 정보가 맞지 않아요. 다시 시도해 주세요.");

  assert.equal(providers.takeKakaoLogin("?code=c&state=whatever"), "로그인 정보가 맞지 않아요. 다시 시도해 주세요.");

  const state = new URL(await providers.kakaoAuthorizeUrl("https://acttub.com")).searchParams.get("state");
  assert.equal(providers.takeKakaoLogin(`?error=access_denied&state=${state}`), "카카오 로그인을 마치지 못했어요.");
});

test("카카오와 네이버의 pending 값은 섞이지 않는다 — 한쪽 콜백이 다른 쪽 state 를 받아들이지 않고 다른 쪽 값을 지우지도 않는다", async () => {
  const naverState = new URL(await providers.naverAuthorizeUrl("https://acttub.com")).searchParams.get("state");
  await providers.kakaoAuthorizeUrl("https://acttub.com");

  assert.equal(
    providers.takeKakaoLogin(`?code=c&state=${naverState}`),
    "로그인 정보가 맞지 않아요. 다시 시도해 주세요.",
  );
  assert.ok(window.sessionStorage.getItem("acttub.web.naver_pending"), "카카오 콜백이 네이버가 둔 값을 지우지 않는다");
  const input = providers.takeNaverLogin(`?code=c&state=${naverState}`);
  assert.equal(input.provider, "naver");
  assert.equal(input.redirect_uri, "https://acttub.com/auth/naver/web");
});

test("로그인 화면: 카카오가 맨 앞 노란 버튼이고 구글과 함께 보이며, 안내는 애플만 앱에서만이라고 한다", async () => {
  serverProviders = ["google", "apple", "kakao"];
  await settle(() => render(react.createElement(AuthFlow, { mode: "login" })));

  const buttons = screen.getAllByRole("button").map((button) => button.textContent);
  assert.equal(buttons[0], "카카오로 계속하기");
  assert.ok(screen.getByRole("button", { name: "카카오로 계속하기" }).className.includes("bg-[#fee500]"));
  assert.equal(screen.queryByRole("button", { name: /다른 방법으로/ }), null, "버튼이 둘이면 접지 않는다");
  assert.ok(screen.getByText("애플 로그인은 지금은 앱에서만 돼요."));
});

test("로그인 화면: 버튼이 셋이면 카카오·구글은 보이고 네이버만 「다른 방법으로」 뒤에 있다", async () => {
  await settle(() => render(react.createElement(AuthFlow, { mode: "signup" })));

  assert.ok(screen.getByRole("button", { name: "카카오로 계속하기" }));
  assert.equal(screen.queryByRole("button", { name: "네이버로 계속하기" }), null);
  await settle(() => fireEvent.click(screen.getByRole("button", { name: /다른 방법으로/ })));
  assert.ok(screen.getByRole("button", { name: "네이버로 계속하기" }));
});

test("카카오가 없으면 화면은 예전 그대로다 — 구글이 큰 버튼, 네이버는 접혀 있고, 안내는 카카오·애플이다", async () => {
  serverProviders = ["google", "apple", "naver"];
  await settle(() => render(react.createElement(AuthFlow, { mode: "login" })));

  assert.equal(screen.queryByRole("button", { name: "카카오로 계속하기" }), null);
  assert.ok(screen.getByRole("button", { name: /다른 방법으로/ }));
  assert.equal(screen.queryByRole("button", { name: "네이버로 계속하기" }), null);
  assert.ok(screen.getByText("카카오·애플 로그인은 지금은 앱에서만 돼요."));
});

test("카카오에서 돌아온 화면: 서버 로그인 요청에 code·verifier·redirect_uri 를 싣고, 새 회원이면 같은 동의 단계로 이어진다", async () => {
  const state = new URL(await providers.kakaoAuthorizeUrl(window.location.origin)).searchParams.get("state");
  const { verifier } = JSON.parse(window.sessionStorage.getItem("acttub.web.kakao_pending"));
  window.history.replaceState(null, "", `/auth/kakao/web?code=kakao-code&state=${state}`);

  await settle(() => render(react.createElement(AuthFlow, { mode: "login", callback: "kakao" })));

  assert.deepEqual(logins().map((call) => call.body), [
    {
      provider: "kakao",
      authorization_code: "kakao-code",
      code_verifier: verifier,
      redirect_uri: `${window.location.origin}/auth/kakao/web`,
      state,
    },
  ]);
  assert.ok(screen.getByRole("checkbox", { name: /모두 동의하기/ }));
  assert.equal(calls.some((call) => call.route === "GET /v2/auth/providers"), false, "돌아온 화면은 제공자 목록을 묻지 않는다");
});

test("카카오에서 돌아온 화면: state 가 맞지 않으면 서버를 부르지 않고 안내와 함께 처음부터 다시 하게 한다(next 는 지킨다)", async () => {
  window.sessionStorage.setItem("acttub.web.login_next", "/reading");
  await providers.kakaoAuthorizeUrl(window.location.origin);
  window.history.replaceState(null, "", "/auth/kakao/web?code=kakao-code&state=forged");

  await settle(() => render(react.createElement(AuthFlow, { mode: "login", callback: "kakao" })));

  assert.equal(logins().length, 0);
  assert.ok(screen.getByText("로그인 정보가 맞지 않아요. 다시 시도해 주세요."));
  await settle(() => fireEvent.click(screen.getByRole("button", { name: "처음부터 다시 하기" })));
  assert.deepEqual(navigation.pushed, ["/login?next=%2Freading"]);
});

test("카카오 동의 화면에서 취소하고 돌아오면 안내만 보이고 서버를 부르지 않는다", async () => {
  const state = new URL(await providers.kakaoAuthorizeUrl(window.location.origin)).searchParams.get("state");
  window.history.replaceState(null, "", `/auth/kakao/web?error=access_denied&error_description=User+denied&state=${state}`);

  await settle(() => render(react.createElement(AuthFlow, { mode: "login", callback: "kakao" })));

  assert.equal(logins().length, 0);
  assert.ok(screen.getByText("카카오 로그인을 마치지 못했어요."));
  assert.ok(screen.getByText("애플 로그인은 지금은 앱에서만 돼요."), "카카오로 로그인하는 화면은 카카오를 앱에서만이라고 하지 않는다");
});

test("콜백 페이지는 검색엔진에 싣지 않는다", () => {
  assert.equal(kakaoPage.metadata.title, "카카오 로그인");
  assert.deepEqual(kakaoPage.metadata.robots, { index: false, follow: false });
});

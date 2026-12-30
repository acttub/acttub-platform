// 개인정보 처리방침 공개 페이지(/privacy). 스토어·푸터·앱이 가리키는 주소다. /terms 와 같은 고지
// (GET /v2/consents/notices)를 받아 서버 정본(consent-docs/privacy_policy.md) 전문을 그대로 그린다.
// 본문은 웹 서버가 받아 HTML에 싣는다. 못 실었으면 브라우저가 받고, 받는 동안은 스켈레톤, 그것도 실패하면
// 빈 화면 대신 짧은 안내와 다시 시도.
import assert from "node:assert/strict";
import { afterEach, beforeEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react } from "./dom-setup.mjs";
import "./fixtures/query-scheduler.mjs";
import "./fixtures/features-next-shims.mjs";

process.env.NEXT_PUBLIC_API_BASE_URL = "";

const { act, cleanup, render, screen, fireEvent } = await import("@testing-library/react");
const { PrivacyPolicyPage } = await import("../src/features/consent/privacy-policy-page.tsx");
const { default: PrivacyRoute } = await import("../src/app/privacy/page.tsx");
const { renderToStaticMarkup } = await import("react-dom/server");
const { requirePrivacyPolicy } = await import("../src/features/consent/privacy-policy.ts");
const { clearTokens, hasGuestSession } = await import("../src/lib/auth/token-store.ts");

const originalFetch = globalThis.fetch;

function jsonResponse(payload, status = 200) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

const privacyPolicy = {
  type: "privacy_policy",
  title: "개인정보 처리방침",
  body: "# Acttub 개인정보 처리방침\n\n수탁사와 위탁 업무를 적어요.",
};

function serve(queue) {
  const calls = [];
  globalThis.fetch = async (input, init = {}) => {
    const path = new URL(String(input), "http://web.test").pathname;
    calls.push(`${init.method ?? "GET"} ${path}`);
    if (path !== "/v2/consents/notices") throw new Error(`예상하지 못한 요청: ${path}`);
    return queue.length > 1 ? queue.shift()() : queue[0]();
  };
  return calls;
}

async function settle() {
  await act(async () => {
    for (let i = 0; i < 5; i += 1) await new Promise((resolve) => setImmediate(resolve));
  });
}

beforeEach(() => clearTokens());

afterEach(() => {
  cleanup();
  globalThis.fetch = originalFetch;
});

test("웹 서버가 받은 본문을 HTML에 싣고, 브라우저는 다시 묻지 않는다", async () => {
  const calls = serve([() => jsonResponse({ notices: [privacyPolicy] })]);

  const page = await PrivacyRoute();
  const html = renderToStaticMarkup(page);
  assert.match(html, /<h1[^>]*>개인정보 처리방침<\/h1>/);
  assert.ok(html.includes("수탁사와 위탁 업무를 적어요."));

  render(page);
  await settle();
  assert.ok(screen.getByText("수탁사와 위탁 업무를 적어요."));
  assert.deepEqual(calls, ["GET /v2/consents/notices"]);
});

test("웹 서버가 못 받으면: 이미지를 구울 때는 브라우저에 맡기고, 띄운 뒤에는 앞 페이지를 지키려 던진다", async () => {
  serve([() => jsonResponse({ detail: "internal_server_error" }, 500)]);
  const env = { NODE_ENV: process.env.NODE_ENV, NEXT_PHASE: process.env.NEXT_PHASE };
  try {
    process.env.NODE_ENV = "production";
    process.env.NEXT_PHASE = "phase-production-build";
    assert.equal((await PrivacyRoute()).props.initial, null);
    delete process.env.NEXT_PHASE;
    await assert.rejects(PrivacyRoute());
  } finally {
    for (const [key, value] of Object.entries(env)) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
  }
});

test("처리방침 전문을 받아 그리고, 받는 동안에는 스켈레톤을 보인다", async () => {
  const calls = serve([() => jsonResponse({ notices: [privacyPolicy] })]);

  render(react.createElement(PrivacyPolicyPage, { initial: null }));
  const skeleton = screen.getByRole("status", { name: "개인정보 처리방침을 불러오는 중" });
  assert.equal(skeleton.getAttribute("aria-busy"), "true");
  assert.equal(screen.queryByText("수탁사와 위탁 업무를 적어요."), null);
  await settle();

  assert.equal(screen.queryByRole("status"), null);
  assert.ok(screen.getByRole("heading", { level: 1, name: "개인정보 처리방침" }));
  assert.ok(screen.getByRole("heading", { level: 3, name: "Acttub 개인정보 처리방침" }));
  assert.ok(screen.getByText("수탁사와 위탁 업무를 적어요."));
  assert.equal(screen.getByRole("link", { name: "안전 약속" }).getAttribute("href"), "/terms");

  // 열람용이다. 버튼이 없고, 이 페이지 때문에 게스트가 생기지도 않는다.
  assert.deepEqual(screen.queryAllByRole("button"), []);
  assert.deepEqual(calls, ["GET /v2/consents/notices"]);
  assert.equal(hasGuestSession(), false);
});

test("못 받으면 빈 화면 대신 안내와 다시 시도를 보이고, 다시 시도하면 다시 받는다", async () => {
  const retry = Promise.withResolvers();
  const calls = serve([
    () => jsonResponse({ detail: "internal_server_error" }, 500),
    () => retry.promise,
  ]);

  render(react.createElement(PrivacyPolicyPage, { initial: null }));
  await settle();

  assert.ok(
    screen.getByRole("heading", { level: 1, name: "개인정보 처리방침을 불러오지 못했어요" }),
  );
  assert.ok(screen.getByRole("alert").textContent.trim().length > 0);

  fireEvent.click(screen.getByRole("button", { name: "다시 시도하기" }));
  assert.ok(await screen.findByRole("status", { name: "개인정보 처리방침을 불러오는 중" }));
  retry.resolve(jsonResponse({ notices: [privacyPolicy] }));
  await settle();

  assert.ok(screen.getByText("수탁사와 위탁 업무를 적어요."));
  assert.deepEqual(calls, ["GET /v2/consents/notices", "GET /v2/consents/notices"]);
});

test("응답에 처리방침이 없으면 빈 페이지 대신 실패로 다룬다", async () => {
  serve([() => jsonResponse({ notices: [] })]);
  assert.throws(() => requirePrivacyPolicy([]), { message: "개인정보 처리방침을 찾지 못했어요. 잠시 뒤 다시 시도해 주세요." });

  render(react.createElement(PrivacyPolicyPage, { initial: null }));
  await settle();
  assert.ok(screen.getByRole("alert"));
  assert.ok(screen.getByRole("button", { name: "다시 시도하기" }));
});

test("같은 주소를 두 번 서버에서 그릴 때 다른 요청의 본문을 돌려주지 않는다", () => {
  for (const body of ["첫 전문", "다음 전문"]) {
    const initial = { ...privacyPolicy, body };
    const html = renderToStaticMarkup(react.createElement(PrivacyPolicyPage, { initial }));
    assert.ok(html.includes(body));
  }
});

// 진짜 카드 등록 창은 토스 SDK 의 requestBillingAuth 를 띄우고, 토스가 브라우저를 success·fail 콜백으로 보낸다
// (docs/specs/billing/subscription.md 「흐름」). 여기서는 토스 화면을 두 링크로 줄였다.
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import net from "node:net";
import { fileURLToPath } from "node:url";
import { after, before, beforeEach, afterEach, test } from "node:test";

import { JSDOM } from "jsdom";
import { chromium } from "playwright-core";

import "../tests/ts-module-loader.mjs";

const appRoot = fileURLToPath(new URL("..", import.meta.url));
const BUILD_HINT = "apps/web 에서 NEXT_PUBLIC_BILLING_WEB_ENABLED=true pnpm build 를 먼저 돌린다(CI web 잡의 Build 와 같다).";

const STATE = "state-e2e";
const CHECKOUT = `/v2/billing/web/checkout/${STATE}`;

const MEMBER = { id: "member-1", email: "actor@example.com", status: "active" };

const FREE = {
  status: "none",
  pro: false,
  amount: 3900,
  period_end: null,
  next_billing_at: null,
  card_company: null,
  card_last4: null,
  provider: null,
  grant_ends_at: null,
  plan: "monthly",
};

const PAID = {
  ...FREE,
  status: "active",
  pro: true,
  provider: "toss",
  period_end: "2027-01-18T03:00:00Z",
  next_billing_at: "2027-01-18T03:00:00Z",
  card_company: "현대",
  card_last4: "1234",
};

function freePort() {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.once("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const { port } = server.address();
      server.close(() => resolve(port));
    });
  });
}

async function startWeb() {
  if (!existsSync(`${appRoot}.next/BUILD_ID`)) throw new Error(`웹 빌드가 없다. ${BUILD_HINT}`);
  const port = await freePort();
  const origin = `http://127.0.0.1:${port}`;
  const server = spawn(process.execPath, [`${appRoot}node_modules/next/dist/bin/next`, "start", "-H", "127.0.0.1", "-p", String(port)], {
    cwd: appRoot,
    stdio: ["ignore", "pipe", "pipe"],
  });
  let log = "";
  server.stdout.on("data", (chunk) => (log += chunk));
  server.stderr.on("data", (chunk) => (log += chunk));
  const deadline = Date.now() + 30_000;
  while (Date.now() < deadline) {
    if (server.exitCode !== null) break;
    try {
      if ((await fetch(`${origin}/pricing`)).ok) return { origin, server };
    } catch {}
    await new Promise((resolve) => setTimeout(resolve, 200));
  }
  server.kill();
  throw new Error(`next start 가 30초 안에 뜨지 않았다.\n${log}`);
}

/** 웹 로그인을 마친 회원의 localStorage 항목. 앱의 token-store 가 쓰는 그대로 만든다. */
async function memberStorage() {
  const { window } = new JSDOM("", { url: "http://127.0.0.1/" });
  globalThis.window = window;
  try {
    const { setMemberTokens } = await import("../src/lib/auth/token-store.ts");
    setMemberTokens({ access_token: "member-access", refresh_token: "member-refresh" }, MEMBER, "google");
  } finally {
    delete globalThis.window;
  }
  const { localStorage } = window;
  return Array.from({ length: localStorage.length }, (_, index) => localStorage.key(index)).map((key) => [key, localStorage.getItem(key)]);
}

function fakeApi(origin) {
  const api = { subscription: FREE, paid: PAID, calls: [], external: [] };
  const routes = {
    "GET /v2/me": () => ({ json: { ...MEMBER, account_type: "member", profile_complete: true, profile: { name: "배우" } } }),
    "GET /v2/billing/me": () => ({ json: api.subscription }),
    "POST /v2/billing/checkout": () => ({
      json: { checkout_url: `${origin}${CHECKOUT}`, return_url: `${origin}/pricing/result`, expires_at: "2026-12-18T10:30:00Z" },
    }),
    [`GET ${CHECKOUT}`]: () => ({
      contentType: "text/html; charset=utf-8",
      body: `<!doctype html><html lang="ko"><head><meta charset="utf-8"><title>토스페이먼츠 카드 등록(대역)</title></head><body>
<h1>카드 등록</h1>
<a href="${CHECKOUT}/success?customerKey=${MEMBER.id}&authKey=auth-e2e">카드 등록하기</a>
<a href="${CHECKOUT}/fail?code=REJECT_CARD_COMPANY">카드사가 거절했어요</a>
</body></html>`,
    }),
    [`GET ${CHECKOUT}/success`]: () => {
      api.subscription = api.paid;
      return { status: 302, headers: { location: `${origin}/pricing/result?status=done` } };
    },
    [`GET ${CHECKOUT}/fail`]: () => ({ status: 302, headers: { location: `${origin}/pricing/result?status=failed` } }),
  };

  async function handle(route) {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin) {
      api.external.push(url.href);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v2/")) return route.continue();
    const key = `${request.method()} ${url.pathname}`;
    api.calls.push({ key, body: request.postData(), authorization: request.headers().authorization ?? null });
    const answer = routes[key]?.() ?? { status: 404, json: { detail: "not_found" } };
    return route.fulfill(answer);
  }

  return { api, handle };
}

let web;
let browser;
let member;
let page;
let api;
let pageErrors;

before(async () => {
  member = await memberStorage();
  web = await startWeb();
  browser = await chromium.launch({ channel: "chrome" });
});

after(async () => {
  await browser?.close();
  web?.server.kill();
});

beforeEach(async () => {
  const context = await browser.newContext({ locale: "ko-KR", timezoneId: "Asia/Seoul" });
  await context.addInitScript((entries) => {
    for (const [key, value] of entries) window.localStorage.setItem(key, value);
  }, member);
  const fake = fakeApi(web.origin);
  api = fake.api;
  await context.route("**/*", fake.handle);
  page = await context.newPage();
  page.setDefaultTimeout(30_000);
  pageErrors = [];
  page.on("pageerror", (error) => pageErrors.push(error.message));
});

afterEach(async () => {
  await page.context().close();
});

async function subscribe(choice, plan = "월 구독") {
  // 정적 HTML 의 버튼은 하이드레이션 전에는 눌러도 아무 일도 없다.
  await page.goto(`${web.origin}/pricing`, { waitUntil: "networkidle" });
  await page.getByText(plan, { exact: true }).click();
  await page.getByRole("button", { name: "Pro 구독하기" }).click();
  await page.waitForURL(`${web.origin}${CHECKOUT}`);
  await page.getByRole("link", { name: choice }).click();
  await page.waitForURL(`${web.origin}/pricing/result?**`);
  // 결과 화면의 정적 HTML 은 서버 상태를 읽기 전부터 「결제하지 못했어요」다. /v2/billing/me 를 반영한 뒤에 읽는다.
  await page.waitForLoadState("networkidle");
  return page.getByRole("heading", { level: 1 }).textContent();
}

async function subscriptionLines(title) {
  await page.goto(`${web.origin}/account`);
  const card = page.getByRole("region", { name: "구독" });
  await card.getByText(title, { exact: true }).waitFor();
  return card.getByRole("listitem").allTextContents();
}

for (const [choice, plan, amount, price] of [
  ["월 구독", "monthly", 3900, "월 3,900원"],
  ["연 구독", "yearly", 32500, "연 32,500원"],
]) {
  test(`${choice}을 골라 카드 등록과 첫 결제가 되면 결과 화면이 결제 완료를, 내 계정이 Pro 이용 중을 보인다`, async () => {
    api.paid = { ...PAID, plan, amount };
    assert.equal(await subscribe("카드 등록하기", choice), "ACTTUB Pro 결제가 완료됐어요");
    assert.equal(new URL(page.url()).search, "?status=done");
    await page.getByText(`${price} 구독이에요.`).waitFor();

    assert.deepEqual(await subscriptionLines("Pro 이용 중"), [`${price} 자동결제`, "다음 결제일 2027년 1월 18일", "현대 끝자리 1234"]);

    const checkout = api.calls.filter((call) => call.key === "POST /v2/billing/checkout");
    assert.deepEqual(checkout, [
      { key: "POST /v2/billing/checkout", body: JSON.stringify({ purpose: "subscribe", plan }), authorization: "Bearer member-access" },
    ]);
    assert.deepEqual(api.external, []);
    assert.deepEqual(pageErrors, []);
  });
}

test("토스가 실패 콜백으로 보내면 결과 화면이 결제하지 못했어요를, 내 계정이 무료 이용을 보인다", async () => {
  assert.equal(await subscribe("카드사가 거절했어요"), "결제하지 못했어요");
  assert.equal(new URL(page.url()).search, "?status=failed");

  assert.deepEqual(await subscriptionLines("무료로 쓰고 있어요"), ["Pro는 월 3,900원, 연 32,500원이에요."]);
  assert.equal(api.subscription, FREE);
  assert.deepEqual(api.external, []);
  assert.deepEqual(pageErrors, []);
});

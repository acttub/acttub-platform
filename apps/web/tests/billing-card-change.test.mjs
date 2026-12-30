// billing.subscription 「결제 수단 바꾸기」 — 내 계정에서 카드를 바꾸고, 토스에서 돌아온 결과를 서버 상태로 말한다.
// 카드 바꾸기로 돌아온 사람에게 첫 결제의 말(「결제가 완료됐어요」)을 하지 않는지가 핵심이다.
import assert from "node:assert/strict";
import { afterEach, beforeEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react, window } from "./dom-setup.mjs";
import "./fixtures/query-scheduler.mjs";
import { navigation, resetNavigation } from "./fixtures/features-next-shims.mjs";

process.env.NEXT_PUBLIC_API_BASE_URL = "";

const { cleanup, fireEvent, render, screen } = await import("@testing-library/react");
const { SessionQueries } = await import("../src/lib/react/page-queries.tsx");
const { SubscriptionCard } = await import("../src/features/billing/subscription-card.tsx");
const { BillingResultApp } = await import("../src/features/billing/billing-result.tsx");
const { rememberCheckoutPurpose, lastCheckoutPurpose } = await import("../src/features/billing/checkout-purpose.ts");
const { clearTokens, setTokens } = await import("../src/lib/auth/token-store.ts");

const originalFetch = globalThis.fetch;
const ME = {
  status: "active", pro: true, amount: 3900, plan: "monthly", provider: "toss", grant_ends_at: null,
  period_end: "2027-01-20T00:00:00Z", next_billing_at: "2027-01-20T00:00:00Z", card_company: "현대", card_last4: "1234",
};

/** 읽을 때마다 states 를 차례로 답하고, 마지막 것은 되풀이한다. */
function serve(...states) {
  const requests = [];
  globalThis.fetch = async (url, init = {}) => {
    requests.push({ url: String(url), body: init.body ? JSON.parse(init.body) : undefined });
    const payload = String(url).endsWith("/checkout")
      ? { checkout_url: "https://acttub.com/v2/billing/web/checkout/s", return_url: "", expires_at: "" }
      : { ...ME, ...(states.length > 1 ? states.shift() : states[0]) };
    return new Response(JSON.stringify(payload), { status: 200, headers: { "Content-Type": "application/json" } });
  };
  return requests;
}

async function act(run) {
  await react.act(async () => {
    run();
    for (let i = 0; i < 8; i += 1) await new Promise((resolve) => setImmediate(resolve));
  });
}

const card = () => act(() => render(react.createElement(SessionQueries, null, react.createElement(SubscriptionCard))));
const result = (status) => {
  window.history.replaceState(null, "", `/pricing/result?status=${status}`);
  return act(() => render(react.createElement(BillingResultApp)));
};
const heading = () => screen.getByRole("heading", { level: 1 }).textContent;

beforeEach(() => {
  window.localStorage.clear();
  resetNavigation();
  setTokens({ access_token: "member-access", refresh_token: "member-refresh" });
});

afterEach(() => {
  cleanup();
  globalThis.fetch = originalFetch;
  clearTokens();
});

test("웹에서 결제한 구독은 내 계정에서 카드 바꾸기 창을 연다", async () => {
  const requests = serve({});
  await card();
  await act(() => fireEvent.click(screen.getByRole("button", { name: "카드 바꾸기" })));
  assert.deepEqual(requests.at(-1).body, { purpose: "change_card" });
  assert.equal(lastCheckoutPurpose(), "change_card");
});

test("결제가 밀린 구독도 카드를 바꿀 수 있고, 해지했거나 스토어에서 산 구독에는 버튼이 없다", async () => {
  for (const [state, shown] of [
    [{ status: "past_due" }, true],
    [{ status: "canceled" }, false],
    [{ status: "expired", pro: false }, false],
    [{ provider: "apple" }, false],
  ]) {
    serve(state);
    await card();
    assert.equal(screen.queryByRole("button", { name: "카드 바꾸기" }) !== null, shown, JSON.stringify(state));
    cleanup();
  }
});

test("카드를 바꾸고 돌아오면 새 카드를 보이고, 결제가 완료됐다고 하지 않는다", async () => {
  rememberCheckoutPurpose("change_card");
  serve({ card_company: "국민", card_last4: "9876" });
  await result("done");
  assert.equal(heading(), "카드를 바꿨어요");
  assert.ok(screen.getByText("이제 국민 끝자리 9876로 결제해요."));
  assert.equal(screen.getByRole("link").getAttribute("href"), "/account");
});

test("실패로 돌아오면 서버 상태에 따라 다음 재시도, 다시 구독하기, 지금 카드 유지를 가른다", async () => {
  rememberCheckoutPurpose("change_card");
  for (const [state, title, body, href] of [
    [{ status: "past_due" }, "결제하지 못했어요", /2027년 1월 20일에 다시 결제를 시도해요/, "/account"],
    [{ status: "expired", pro: false }, "구독이 끝났어요", /다시 구독하면/, "/pricing"],
    [{}, "카드를 바꾸지 못했어요", /지금 카드는 그대로예요/, "/account"],
  ]) {
    serve(state);
    await result("failed");
    assert.equal(heading(), title);
    assert.match(document.body.textContent, body);
    assert.equal(screen.getByRole("link").getAttribute("href"), href);
    cleanup();
  }
});

test("밀린 결제의 결과를 모르면 다시 확인할 수 있고, 결제가 되면 바뀐 카드로 넘어간다", async () => {
  rememberCheckoutPurpose("change_card");
  serve({ status: "past_due" }, { status: "active" });
  await result("unknown");
  assert.equal(heading(), "결제 결과를 확인하고 있어요");
  await act(() => fireEvent.click(screen.getByRole("button", { name: "다시 확인하기" })));
  assert.equal(heading(), "카드를 바꿨어요");
});

test("카드 바꾸기 창을 닫으면 내 계정으로 돌아가고, 첫 결제 창을 닫으면 지금처럼 취소를 알린다", async () => {
  serve({});
  rememberCheckoutPurpose("change_card");
  await result("canceled");
  assert.deepEqual(navigation.pushed, ["/account"]);
  cleanup();

  serve({ status: "none", pro: false });
  rememberCheckoutPurpose("subscribe");
  await result("canceled");
  assert.equal(heading(), "결제를 취소했어요");
});

test("해지 직전 시작한 조회의 늦은 답이 해지 완료를 되돌리지 않는다", async (t) => {
  t.mock.timers.enable({ apis: ["Date"], now: Date.now() });
  const late = Promise.withResolvers();
  let reads = 0;
  let writes = 0;
  globalThis.fetch = async (url) => {
    if (url.endsWith("/cancel")) {
      writes++;
      return Response.json({ ...ME, status: "canceled" });
    }
    return ++reads === 1 ? Response.json(ME) : late.promise;
  };
  await card();
  fireEvent.click(screen.getByRole("button", { name: "구독 해지하기" }));
  t.mock.timers.tick(30_000);
  await act(() => window.dispatchEvent(new window.Event("visibilitychange")));
  assert.equal(reads, 2);
  await act(() => fireEvent.click(screen.getByRole("button", { name: "해지" })));
  assert.equal(writes, 1);
  await act(() => late.resolve(Response.json(ME)));
  assert.match(screen.getByRole("status").textContent, /해지했어요/);
  assert.equal(screen.queryByRole("button", { name: "카드 바꾸기" }), null);
});

test("카드 결과는 503 뒤에도 탭 복귀나 재연결로 자동 확인하지 않는다", async () => {
  rememberCheckoutPurpose("change_card");
  let calls = 0;
  globalThis.fetch = async () => {
    calls++;
    return Response.json({}, { status: 503 });
  };
  await result("unknown");
  assert.equal(screen.getByRole("button", { name: "다시 확인하기" }).disabled, false);
  await act(() => {
    for (const event of ["visibilitychange", "offline", "online"]) window.dispatchEvent(new window.Event(event));
  });
  assert.equal(calls, 1);
});

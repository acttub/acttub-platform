// 내 계정 화면의 조회나 탈퇴가 한 번 실패했을 때. 새로고침하지 않고 그 자리에서 다시 할 수 있어야 한다.
import assert from "node:assert/strict";
import { afterEach, beforeEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react, window } from "./dom-setup.mjs";
import "./fixtures/query-scheduler.mjs";
import "./fixtures/features-next-shims.mjs";
import { tokenPair } from "./fixtures/account-token.mjs";

process.env.NEXT_PUBLIC_API_BASE_URL = "";

const { cleanup, fireEvent, render, screen } = await import("@testing-library/react");
const { AccountView } = await import("../src/features/account/account-view.tsx");
const { clearTokens, setMemberTokens } = await import("../src/lib/auth/token-store.ts");

const originalFetch = globalThis.fetch;
const ME = { id: "member-1", email: "actor@example.com", status: "active", profile: { name: "배우" } };

const json = (payload, status = 200) =>
  new Response(JSON.stringify(payload), { status, headers: { "Content-Type": "application/json" } });

/** 정한 요청만 답하고 나머지(구독·문의·동의)는 404 다. */
function serve(replies) {
  globalThis.fetch = async (url, options = {}) => {
    const reply = replies[`${options.method ?? "GET"} ${String(url)}`];
    return reply ? reply() : json({ detail: "not_found" }, 404);
  };
}

async function act(run) {
  await react.act(async () => {
    run();
    for (let i = 0; i < 8; i += 1) await new Promise((resolve) => setImmediate(resolve));
  });
}

const open = () => act(() => render(react.createElement(AccountView)));

beforeEach(() => {
  window.localStorage.clear();
  setMemberTokens({ access_token: "a", refresh_token: "r" }, { id: "member-1", email: null, status: "active" }, "google");
});

afterEach(() => {
  cleanup();
  clearTokens();
  globalThis.fetch = originalFetch;
});

test("계정 조회가 잠깐 실패하면 로그인으로 보내지 않고 그 자리에서 다시 시도한다", async () => {
  let fail = true;
  serve({ "GET /v2/me": () => (fail ? json({ detail: "internal_server_error" }, 500) : json(ME)) });

  await open();
  assert.equal(screen.queryByRole("link", { name: "다시 로그인하기" }), null);

  fail = false;
  await act(() => fireEvent.click(screen.getByRole("button", { name: "다시 시도하기" })));
  assert.ok(screen.getByText("배우"));
});

test("로그인이 풀린 401 이면 다시 로그인하러 보낸다", async () => {
  serve({
    "GET /v2/me": () => json({ detail: "invalid or missing access token" }, 401),
    "POST /v2/auth/refresh": () => json({ detail: "invalid_refresh_token" }, 401),
  });

  await open();

  assert.equal(screen.queryByRole("button", { name: "다시 시도하기" }), null);
  assert.ok(screen.getAllByRole("link", { name: /로그인/ }).length > 0);
});

/** 다른 탭에서 그 회원으로 로그인했다. */
const signInElsewhere = (id) =>
  act(() => setMemberTokens(tokenPair(id), { id, email: null, status: "active" }, "google"));

test("다른 탭에서 다른 회원이 로그인하면 앞사람의 정보를 지우고 새로 읽는다", async () => {
  setMemberTokens(tokenPair("member-1"), { id: "member-1", email: null, status: "active" }, "google");
  serve({ "GET /v2/me": () => json(ME) });
  await open();
  assert.ok(screen.getByText("배우"));

  serve({ "GET /v2/me": () => json({ ...ME, id: "member-2", profile: { name: "다음 사람" } }) });
  await signInElsewhere("member-2");

  assert.ok(!screen.queryByText("배우"));
  assert.ok(screen.getByText("다음 사람"));
});

test("같은 회원의 토큰만 바뀌면 화면을 그대로 둔다", async () => {
  setMemberTokens(tokenPair("member-1"), { id: "member-1", email: null, status: "active" }, "google");
  let reads = 0;
  serve({ "GET /v2/me": () => { reads += 1; return json(ME); } });
  await open();
  const before = reads;

  await act(() => setMemberTokens(tokenPair("member-1", 2), { id: "member-1", email: null, status: "active" }, "google"));

  assert.ok(screen.getByText("배우"));
  assert.equal(reads, before);
});

test("탈퇴가 실패하면 화면을 지우지 않고 버튼 아래에 알리고, 바로 다시 누를 수 있다", async () => {
  let attempts = 0;
  serve({
    "GET /v2/me": () => json(ME),
    "DELETE /v2/me": () => {
      attempts += 1;
      return json({ detail: "internal_server_error" }, 500);
    },
  });
  await open();
  await act(() => fireEvent.click(screen.getByRole("button", { name: "회원 탈퇴" })));

  await act(() => fireEvent.click(screen.getByRole("button", { name: "탈퇴" })));

  assert.equal(screen.getByRole("alert").textContent, "탈퇴하지 못했어요. 잠시 뒤 다시 시도해 주세요.");
  assert.ok(screen.getByText("배우"));
  await act(() => fireEvent.click(screen.getByRole("button", { name: "탈퇴" })));
  assert.equal(attempts, 2);
});

test("이전 회원의 늦은 비활성 답은 새 회원의 세션을 지우지 않는다", async () => {
  const late = Promise.withResolvers();
  serve({ "GET /v2/me": () => late.promise });
  await open();
  serve({ "GET /v2/me": () => json({ ...ME, id: "member-2", profile: { name: "다음 사람" } }) });
  await signInElsewhere("member-2");
  assert.ok(screen.getByText("다음 사람"));
  await act(() => late.resolve(json({ detail: "account_deactivated" }, 403)));
  assert.ok(screen.getByText("다음 사람"));
});

test("조회 중 한 번 쓰는 토큰 갱신이 503이면 조회부터 반복하지 않는다", async () => {
  let refreshes = 0;
  serve({
    "GET /v2/me": () => json({}, 401),
    "POST /v2/auth/refresh": () => { refreshes++; return json({}, 503); },
  });
  await open();
  assert.ok(screen.getByRole("button", { name: "다시 시도하기" }));
  await act(() => {
    for (const event of ["visibilitychange", "offline", "online"]) window.dispatchEvent(new window.Event(event));
  });
  assert.equal(refreshes, 1);
});

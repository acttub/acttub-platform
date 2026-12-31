// 로그인 방법 조회(/v2/auth/providers)가 200 인데 약속한 모양이 아닐 때. 화면이 깨지지 않고 앱으로 안내해야 한다.
import assert from "node:assert/strict";
import { afterEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react, window } from "./dom-setup.mjs";
import "./fixtures/query-scheduler.mjs";
import "./fixtures/features-next-shims.mjs";

process.env.NEXT_PUBLIC_API_BASE_URL = "";

const { cleanup, render, screen } = await import("@testing-library/react");
const { AuthFlow } = await import("../src/features/auth/auth-flow.tsx");

const originalFetch = globalThis.fetch;
const NOTICE = "지금은 웹에서 계속할 수 없어요. 앱에서 가입하거나 로그인해 주세요.";

afterEach(() => {
  cleanup();
  window.sessionStorage.clear();
  globalThis.fetch = originalFetch;
});

async function open(props) {
  await react.act(async () => {
    render(react.createElement(AuthFlow, { mode: "login", ...props }));
    for (let i = 0; i < 8; i += 1) await new Promise((resolve) => setImmediate(resolve));
  });
}

const ANSWERS = {
  "빈 객체": () => new Response("{}", { status: 200, headers: { "Content-Type": "application/json" } }),
  "목록 자리에 null": () => new Response('{"providers":null}', { status: 200, headers: { "Content-Type": "application/json" } }),
  "중간 장비가 준 HTML": () => new Response("<html><body>Sign in to Wi-Fi</body></html>", { status: 200, headers: { "Content-Type": "text/html" } }),
};

for (const [name, answer] of Object.entries(ANSWERS)) {
  test(`로그인 방법 조회의 답이 ${name}이면 앱으로 안내한다`, async () => {
    globalThis.fetch = async () => answer();
    await open();
    assert.ok(screen.getByText(NOTICE));
  });
}

test("웹 서버가 미리 받은 로그인 방법이 목록이 아니어도 앱으로 안내한다", async () => {
  globalThis.fetch = async () => {
    throw new Error("미리 받은 답이 있으면 브라우저는 묻지 않는다");
  };
  await open({ known: "google" });
  assert.ok(screen.getByText(NOTICE));
});

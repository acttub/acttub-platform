// 오류 수집 도구는 화면이 뜬 뒤에 받는다. 받기 전에 난 오류가 빠지거나 두 번 가지 않고, 처음부터 켜져 있었을 때와 같은
// 표시(처리되지 않은 오류)로 남는지 진짜 브라우저용 SDK 로 본다. 진입점은 SDK 가 window.onerror 에 거는 처리기로 다시
// 넘기므로, SDK 가 거는 방식을 바꾸면 여기서 걸려야 한다. 그래서 대역을 쓰지 않는다.
import assert from "node:assert/strict";
import { registerHooks } from "node:module";
import { test } from "node:test";

import "./ts-module-loader.mjs";
import { window } from "./mount-probe.mjs";
import "./fixtures/features-next-shims.mjs";

process.env.NEXT_PUBLIC_SENTRY_DSN = "https://public@o1.ingest.sentry.io/1";

registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier.startsWith("@sentry/")) return nextResolve(specifier, { ...context, conditions: ["browser", "import"] });
    if (/^next\/[\w-]+$/.test(specifier) && context.parentURL?.includes("@sentry")) return nextResolve(`${specifier}.js`, context);
    return nextResolve(specifier, context);
  },
});

// 브라우저에서는 window 와 전역이 하나다. 시험 화면은 둘이 따로라 SDK 가 쓰는 자리를 잇는다.
globalThis.addEventListener = window.addEventListener.bind(window);
globalThis.removeEventListener = window.removeEventListener.bind(window);
for (const name of ["onerror", "onunhandledrejection"]) {
  Object.defineProperty(window, name, { get: () => globalThis[name], set: (handler) => (globalThis[name] = handler) });
}
window.addEventListener("error", (e) => globalThis.onerror?.(e.message, e.filename, e.lineno, e.colno, e.error));
window.addEventListener("unhandledrejection", (e) => globalThis.onunhandledrejection?.(e));

const fail = (message) => {
  const error = new TypeError(message);
  window.dispatchEvent(
    new window.ErrorEvent("error", { message: `Uncaught TypeError: ${message}`, filename: "http://web.test/a.js", lineno: 3, colno: 5, error }),
  );
};
const reject = (message) => window.dispatchEvent(Object.assign(new window.Event("unhandledrejection"), { reason: new Error(message) }));

test("도구를 받기 전에 난 오류도 한 번씩, 처리되지 않은 오류로 보낸다", async () => {
  const sent = [];
  globalThis.fetch = async (_url, { body }) => {
    const event = JSON.parse(String(body).split("\n")[2]);
    for (const { type, value, mechanism } of event.exception?.values ?? []) sent.push(`${type}: ${value} / ${mechanism.type} ${mechanism.handled}`);
    return new Response("{}");
  };
  const arrived = async (count) => {
    for (let i = 0; i < 200 && sent.length < count; i += 1) await new Promise((resolve) => setTimeout(resolve, 25));
    // 겹쳐 가는 것이 있으면 이 사이에 온다.
    await new Promise((resolve) => setTimeout(resolve, 50));
  };

  await import("../src/instrumentation-client.ts");
  fail("첫 오류");
  reject("첫 거절");
  await arrived(2);
  const early = [
    "TypeError: 첫 오류 / auto.browser.global_handlers.onerror false",
    "Error: 첫 거절 / auto.browser.global_handlers.onunhandledrejection false",
  ];
  assert.deepEqual(sent, early);

  fail("받은 뒤의 오류");
  await arrived(3);
  assert.deepEqual(sent, [...early, "TypeError: 받은 뒤의 오류 / auto.browser.global_handlers.onerror false"]);
});

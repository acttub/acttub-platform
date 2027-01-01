// PostHog SDK 가 스스로 싣는 주소. 칸이 여럿이고 버전마다 늘어서, 대역이 아니라 진짜 SDK 를 띄워 밖으로 나가는 글 전체를 본다.
import assert from "node:assert/strict";
import { realpathSync } from "node:fs";
import { registerHooks } from "node:module";
import { after, test } from "node:test";
import { fileURLToPath, pathToFileURL } from "node:url";
import { gunzipSync } from "node:zlib";

import "./ts-module-loader.mjs";
import { window } from "./dom-setup.mjs";

const packageDir = realpathSync(fileURLToPath(new URL("../node_modules/posthog-js", import.meta.url)));
registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier === "posthog-js") return { url: pathToFileURL(`${packageDir}/dist/module.mjs`).href, shortCircuit: true };
    return nextResolve(specifier, context);
  },
});

for (const name of ["navigator", "localStorage", "sessionStorage", "history", "MouseEvent"]) {
  Object.defineProperty(globalThis, name, { configurable: true, value: window[name] });
}
process.env.NEXT_PUBLIC_POSTHOG_KEY = "test-key";
process.env.NEXT_PUBLIC_POSTHOG_LOCAL = "1";
// 원격 설정을 받은 것으로 둔다. 이것이 있어야 클릭 수집이 켜진다.
window._POSTHOG_REMOTE_CONFIG = { "test-key": { config: { supportedCompression: [], autocapture_opt_out: false }, siteApps: [] } };

const sent = [];
globalThis.fetch = window.fetch = async (_url, { body } = {}) => {
  const bytes = body?.arrayBuffer ? Buffer.from(await body.arrayBuffer()) : Buffer.from(body ?? "");
  const text = (bytes[0] === 0x1f && bytes[1] === 0x8b ? gunzipSync(bytes) : bytes).toString();
  if (text) sent.push(text);
  return new Response("{}", { status: 200 });
};

// SDK 가 남긴 타이머가 시험 프로세스를 붙잡는다.
after(() => setImmediate(() => process.exit()));

const go = (path) => window.history.pushState(null, "", path);

test("SDK 가 보내는 모든 칸에서 주소의 일회용 값과 포트폴리오 이름이 빠지고, 유입 값과 화면의 자리는 남는다", async () => {
  Object.defineProperty(window.document, "referrer", { configurable: true, value: "http://localhost:3000/p/hidden-name?x=hidden-ref" });
  window.history.replaceState(null, "", "/auth/naver/web?code=hidden-code&state=hidden-state&utm_source=insta#hidden-hash");
  const { startPostHog } = await import("../src/lib/analytics/posthog.ts");

  await startPostHog("member-1");
  window.document.body.innerHTML = `<a href="/p/hidden-name?code=hidden-href"><button>열기</button></a><a href="https://example.com/p/hidden-name?q=hidden-out">밖으로</a>`;
  for (const target of window.document.querySelectorAll("button, a:last-child")) {
    target.addEventListener("click", (event) => event.preventDefault());
    target.click();
  }
  go("/p/hidden-name?code=hidden-next");
  go("/account");

  const names = () => sent.flatMap((text) => (JSON.parse(text).batch ?? []).map(({ event }) => event));
  for (let i = 0; i < 80 && names().length < 5; i += 1) await new Promise((resolve) => setTimeout(resolve, 100));

  assert.deepEqual(names().sort(), ["$autocapture", "$autocapture", "$identify", "$pageview", "$pageview"]);
  const all = sent.join("\n");
  assert.deepEqual(all.match(/"[^"]*"\s*:\s*"[^"]*hidden-[^"]*/g), null);
  assert.ok(!all.includes("hidden-"));
  assert.ok(all.includes('"$current_url":"http://localhost:3000/auth/naver/web?utm_source=insta"'));
  assert.ok(all.includes('"$pathname":"/p/<slug>"'));
  assert.ok(all.includes('href=\\"/p/<slug>\\"'));
});

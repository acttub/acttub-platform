// 실행: node --test deploy/maintenance/maintenance.test.mjs
// Cloudflare API와 공개 주소를 흉내 낸 가짜 세계에서 켜기·끄기를 끝까지 돌린다. route가 걸린 호스트의 요청은
// 스크립트가 실제로 올린 Worker 코드가 답한다.
import assert from "node:assert/strict";
import { chmod, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";

import { classify, main, parseUntil, readToken, SCRIPT_NAME } from "./maintenance.mjs";
import worker, { DEFAULT_MESSAGE, PAGE_MARKER } from "./worker.mjs";

const WORKER_CODE = await readFile(new URL("./worker.mjs", import.meta.url), "utf8");

/** 홈서버. healthy가 false면 꺼진 서버처럼 Cloudflare 530을 낸다. */
function origin(url, healthy = true) {
  if (!healthy) return new Response("error code: 1033", { status: 530 });
  const { pathname } = new URL(url);
  if (pathname === "/health") return Response.json({ status: "ok", commit: "abc1234" });
  if (pathname.startsWith("/v2/")) return Response.json({ detail: "새 버전이 나왔어요. 스토어에서 업데이트해 주세요." }, { status: 426 });
  return new Response("<!doctype html><title>Acttub</title>", { headers: { "content-type": "text/html" } });
}

// Worker가 /health를 넘길 때 부르는 fetch. 가짜 세계는 서버가 살아 있다.
globalThis.fetch = async (request) => origin(request.url);

function world({ routes = [], healthy = true, propagates = true } = {}) {
  const state = { routes: routes.map((r, i) => ({ id: `r${i}`, ...r })), calls: [], upload: null, nextId: 100 };
  const ok = (result) => Response.json({ success: true, errors: [], result });
  state.fetch = async (url, init = {}) => {
    const u = new URL(url);
    const method = init.method ?? "GET";
    if (u.host === "api.cloudflare.com") {
      const path = u.pathname.replace("/client/v4", "") + u.search;
      state.calls.push({ method, path, auth: init.headers?.authorization, body: init.body });
      if (path === "/zones?name=acttub.com") return ok([{ id: "z1", account: { id: "a1" } }]);
      if (method === "GET" && path === "/zones/z1/workers/routes") return ok(state.routes);
      if (method === "POST" && path === "/zones/z1/workers/routes") {
        const route = { id: `r${state.nextId++}`, ...JSON.parse(init.body) };
        state.routes.push(route);
        return ok(route);
      }
      if (method === "DELETE" && path.startsWith("/zones/z1/workers/routes/")) {
        state.routes = state.routes.filter((r) => r.id !== path.split("/").pop());
        return ok(null);
      }
      if (method === "PUT" && path === `/accounts/a1/workers/scripts/${SCRIPT_NAME}`) {
        const metadata = JSON.parse(await init.body.get("metadata").text());
        const code = await init.body.get(metadata.main_module).text();
        const module = await import(`data:text/javascript,${encodeURIComponent(code)}`);
        const env = Object.fromEntries(metadata.bindings.map((b) => [b.name, b.text]));
        state.upload = { metadata, run: (request) => module.default.fetch(request, env) };
        return ok({});
      }
      return Response.json({ success: false, errors: [{ code: 7003, message: "no route" }] }, { status: 404 });
    }
    const attached = state.routes.some((r) => r.script === SCRIPT_NAME && r.pattern === `${u.host}/*`);
    if (attached && propagates && state.upload) return state.upload.run(new Request(url, init));
    return origin(url, healthy);
  };
  return state;
}

function run(argv, state) {
  let clock = Date.parse("2026-12-02T00:00:00Z");
  const lines = [];
  const deps = {
    fetch: state.fetch,
    token: async () => "cf-token",
    workerCode: async () => WORKER_CODE,
    log: (line) => lines.push(line),
    sleep: async (ms) => void (clock += ms),
    now: () => clock,
  };
  return main(argv, deps).then((code) => ({ code, out: lines.join("\n"), lines }));
}

const writes = (state) => state.calls.filter((c) => c.method !== "GET");

test("Worker는 /v2 요청에 503 maintenance JSON을 낸다", async () => {
  const res = await worker.fetch(new Request("https://acttub.com/v2/me"), {});
  assert.equal(res.status, 503);
  assert.equal(res.headers.get("retry-after"), "60");
  assert.equal(res.headers.get("cache-control"), "no-store");
  assert.deepEqual(await res.json(), { detail: "maintenance", message: DEFAULT_MESSAGE, until: null });

  const env = { MAINTENANCE_MESSAGE: "DB를 옮기고 있어요.", MAINTENANCE_UNTIL: "2026-12-02T03:00+09:00" };
  const body = await (await worker.fetch(new Request("https://acttub.com/v2"), env)).json();
  assert.deepEqual(body, { detail: "maintenance", message: "DB를 옮기고 있어요.", until: "2026-12-02T03:00+09:00" });
});

test("Worker는 그 밖의 페이지에 한국어 점검 페이지를 낸다", async () => {
  const env = { MAINTENANCE_MESSAGE: "<b>손보는 중</b>", MAINTENANCE_UNTIL: "2026-12-01T18:00:00Z" };
  for (const path of ["/", "/e/123", "/v2x"]) {
    const res = await worker.fetch(new Request(`https://acttub.com${path}`), env);
    assert.equal(res.status, 503);
    assert.match(res.headers.get("content-type"), /^text\/html/);
    const html = await res.text();
    assert.ok(html.includes(PAGE_MARKER));
    assert.match(html, /지금은 점검 중이에요/);
    assert.match(html, /&lt;b&gt;손보는 중&lt;\/b&gt;/);
    assert.match(html, /12월 2일 오전 3:00까지 예정이에요/);
    assert.doesNotMatch(html, /<(script|link|img)\b/);
  }
  const head = await worker.fetch(new Request("https://acttub.com/", { method: "HEAD" }), {});
  assert.equal(head.status, 503);
  assert.equal(await head.text(), "");
});

test("읽을 수 없는 예정 시각은 싣지 않는다", async () => {
  const env = { MAINTENANCE_UNTIL: "곧" };
  assert.equal((await (await worker.fetch(new Request("https://acttub.com/v2/me"), env)).json()).until, null);
  assert.doesNotMatch(await (await worker.fetch(new Request("https://acttub.com/"), env)).text(), /예정이에요/);
});

test("Worker는 /health만 서버로 넘긴다", async () => {
  const res = await worker.fetch(new Request("https://acttub.com/health"), {});
  assert.equal(res.status, 200);
  assert.equal((await res.json()).commit, "abc1234");
});

test("토큰 파일은 600이어야 읽는다", async () => {
  const dir = await mkdtemp(join(tmpdir(), "maintenance-token-"));
  try {
    const path = join(dir, "token");
    await writeFile(path, "secret-token\n");
    await chmod(path, 0o644);
    await assert.rejects(readToken(path), /권한이 644/);
    await chmod(path, 0o600);
    assert.equal(await readToken(path), "secret-token");
  } finally {
    await rm(dir, { recursive: true });
  }
});

test("예정 시각은 시간대가 있어야 받는다", () => {
  assert.equal(parseUntil(undefined), null);
  assert.equal(parseUntil("2026-12-02T03:00+09:00"), "2026-12-02T03:00+09:00");
  assert.equal(parseUntil("2026-12-01T18:00:00Z"), "2026-12-01T18:00:00Z");
  assert.throws(() => parseUntil("2026-12-02T03:00"), /시간대/);
  assert.throws(() => parseUntil("내일+09:00"), /시간대/);
});

test("응답 판정은 Worker의 표시만 점검으로 본다", () => {
  assert.equal(classify("api", { status: 503, text: '{"detail":"maintenance"}' }), "maintenance");
  assert.equal(classify("api", { status: 503, text: '{"detail":"internal"}' }), "server");
  assert.equal(classify("api", { status: 503, text: "<html>" }), "server");
  assert.equal(classify("api", { status: 426, text: '{"detail":"maintenance"}' }), "server");
  assert.equal(classify("page", { status: 503, text: `<html>${PAGE_MARKER}` }), "maintenance");
  assert.equal(classify("page", { status: 503, text: "Service Unavailable" }), "server");
  assert.equal(classify("page", { status: 530, text: "error code: 1033" }), "server");
});

test("on dev: 문구·시각과 함께 올리고 dev route만 건 뒤 점검 응답을 연달아 확인한다", async () => {
  const state = world();
  const { code, out } = await run(["on", "dev", "--until", "2026-12-02T03:00+09:00", "--message", "시험 중"], state);
  assert.equal(code, 0, out);
  assert.deepEqual(state.upload.metadata.bindings, [
    { type: "plain_text", name: "MAINTENANCE_MESSAGE", text: "시험 중" },
    { type: "plain_text", name: "MAINTENANCE_UNTIL", text: "2026-12-02T03:00+09:00" },
  ]);
  assert.equal(state.upload.metadata.main_module, "worker.mjs");
  assert.deepEqual(state.routes.map((r) => [r.pattern, r.script]), [["dev.acttub.com/*", SCRIPT_NAME]]);
  assert.ok(state.calls.every((c) => c.auth === "Bearer cf-token"));
  assert.match(out, /API 503 점검 · 페이지 503 점검 {2}\(연속 5\/5\)/);
  assert.match(out, /점검 켜짐: dev\.acttub\.com/);
  // 켠 뒤 운영 주소는 그대로다.
  const prod = await state.fetch("https://acttub.com/v2/maintenance-check");
  assert.equal(prod.status, 426);
});

test("on: 문구·시각을 빼면 Worker 기본값을 쓴다", async () => {
  const state = world();
  const { code } = await run(["on", "prod"], state);
  assert.equal(code, 0);
  assert.deepEqual(state.upload.metadata.bindings, []);
  const body = await (await state.fetch("https://acttub.com/v2/me")).json();
  assert.deepEqual(body, { detail: "maintenance", message: DEFAULT_MESSAGE, until: null });
});

test("on: 이미 걸린 route는 다시 걸지 않는다", async () => {
  const state = world({ routes: [{ pattern: "acttub.com/*", script: SCRIPT_NAME }] });
  const { code, out } = await run(["on", "prod"], state);
  assert.equal(code, 0);
  assert.deepEqual(writes(state).map((c) => c.method), ["PUT"]);
  assert.match(out, /이미 걸려 있다/);
});

test("on: 같은 pattern에 다른 Worker가 있으면 아무것도 바꾸지 않는다", async () => {
  const state = world({ routes: [{ pattern: "acttub.com/*", script: "someone-else" }] });
  const { code, out } = await run(["on", "prod"], state);
  assert.equal(code, 1);
  assert.deepEqual(writes(state), []);
  assert.match(out, /다른 Worker\(someone-else\)/);
});

test("on: 응답이 점검으로 바뀌지 않으면 3분 뒤 실패로 끝난다", async () => {
  const state = world({ propagates: false });
  const { code, lines } = await run(["on", "prod"], state);
  assert.equal(code, 1);
  assert.equal(lines.filter((l) => l.includes("연속 0/5")).length, 37);
  assert.match(lines.at(-1), /바뀌지 않았다/);
});

test("off: 서버가 답하지 않으면 route를 떼지 않는다", async () => {
  const state = world({ routes: [{ pattern: "acttub.com/*", script: SCRIPT_NAME }], healthy: false });
  state.upload = { run: (request) => worker.fetch(request, {}) };
  // Worker가 넘긴 /health도 꺼진 서버의 530이다.
  globalThis.fetch = async (request) => origin(request.url, false);
  try {
    const { code, out } = await run(["off", "prod"], state);
    assert.equal(code, 1);
    assert.deepEqual(state.calls, []);
    assert.match(out, /\/health 530 비정상/);
  } finally {
    globalThis.fetch = async (request) => origin(request.url);
  }
});

test("off: /health가 정상이면 우리 route만 떼고 서버 응답을 연달아 확인한다", async () => {
  const state = world({
    routes: [
      { pattern: "acttub.com/*", script: SCRIPT_NAME },
      { pattern: "dev.acttub.com/*", script: SCRIPT_NAME },
      { pattern: "acttub.com/relay/*", script: "acttub-sentry-slack" },
    ],
  });
  state.upload = { run: (request) => worker.fetch(request, {}) };
  const { code, out } = await run(["off", "prod"], state);
  assert.equal(code, 0, out);
  assert.deepEqual(writes(state).map((c) => [c.method, c.path]), [["DELETE", "/zones/z1/workers/routes/r0"]]);
  assert.deepEqual(state.routes.map((r) => r.pattern), ["dev.acttub.com/*", "acttub.com/relay/*"]);
  assert.match(out, /\/health 200 정상/);
  assert.match(out, /API 426 서버 · 페이지 200 서버 {2}\(연속 5\/5\)/);
});

test("off --force: 서버 확인 없이 뗀다", async () => {
  const state = world({ routes: [{ pattern: "acttub.com/*", script: SCRIPT_NAME }], healthy: false });
  const { code, out } = await run(["off", "prod", "--force"], state);
  assert.equal(code, 0, out);
  assert.deepEqual(state.routes, []);
  assert.match(out, /API 530 서버/);
});

test("status: 걸린 route와 두 호스트의 응답을 보여 준다", async () => {
  const state = world({ routes: [{ pattern: "dev.acttub.com/*", script: SCRIPT_NAME }] });
  state.upload = { run: (request) => worker.fetch(request, {}) };
  const { code, out } = await run(["status"], state);
  assert.equal(code, 0);
  assert.match(out, /걸린 route: dev\.acttub\.com\/\*/);
  assert.match(out, /^acttub\.com {2}API 426 서버/m);
  assert.match(out, /^dev\.acttub\.com {2}API 503 점검 · 페이지 503 점검/m);
});

test("잘못된 명령은 도움말과 2로 끝난다", async () => {
  for (const argv of [[], ["on"], ["on", "staging"], ["restart"], ["on", "prod", "--bogus"]]) {
    const { code, out } = await run(argv, world());
    assert.equal(code, 2, argv.join(" "));
    assert.match(out, /점검 Worker를 켜고 끈다/);
  }
  const { code, out } = await run(["on", "prod", "--until", "03:00"], world());
  assert.equal(code, 1);
  assert.match(out, /시간대/);
});

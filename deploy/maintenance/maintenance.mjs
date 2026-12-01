#!/usr/bin/env node
// 점검 Worker(worker.mjs)를 켜고 끈다. 맥북에서 실행한다. 순서는 DEPLOY-HOME §7.
// 켜기: Worker를 안내 문구·예정 시각과 함께 올리고 route를 건 뒤, 공개 주소의 응답이 점검으로 바뀔 때까지 여러 번 본다.
// 끄기: /health(Worker가 서버로 넘긴다)로 서버가 살아났는지 본 뒤 route를 떼고, 응답이 서버로 돌아올 때까지 본다.
// Worker는 올려 둔 채로 둔다. route가 없으면 아무 요청도 받지 않는다.

import { readFile, stat } from "node:fs/promises";
import { homedir } from "node:os";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { parseArgs } from "node:util";

import { PAGE_MARKER } from "./worker.mjs";

export const SCRIPT_NAME = "acttub-maintenance";
export const HOSTS = { prod: "acttub.com", dev: "dev.acttub.com" };
const ZONE = "acttub.com";
const CF_API = "https://api.cloudflare.com/client/v4";
const COMPATIBILITY_DATE = "2026-09-01";
// 토큰 발급(권한 셋)은 HELP에 적는다. 저장소에는 넣지 않는다.
export const TOKEN_FILE = [".config", "acttub", "cloudflare-maintenance-token"];

// route를 건 뒤 5~20초에 퍼지기 시작해 약 1분 안에 모든 요청에 닿았다(2026-12-01 dev 측정). 넉넉히 본다.
const PROBE_INTERVAL_MS = 5_000;
const PROBE_TIMEOUT_MS = 180_000;
const STREAK_NEEDED = 5;

const HELP = `점검 Worker를 켜고 끈다(DEPLOY-HOME §7).

  node deploy/maintenance/maintenance.mjs on <prod|dev> [--until 2026-12-02T03:00+09:00] [--message "안내 문구"]
  node deploy/maintenance/maintenance.mjs off <prod|dev> [--force]
  node deploy/maintenance/maintenance.mjs status

on      Worker를 올리고 route(<호스트>/*)를 건 뒤, API와 페이지가 ${STREAK_NEEDED}번 연달아 점검으로 답할 때까지 본다.
        --until은 끝나는 예정 시각(시간대 포함), --message는 안내 문구다. 빼면 화면에 예정 시각이 없고 기본 문구가 나간다.
off     /health가 200이어야 route를 뗀다(--force는 이 확인을 건너뛴다). 응답이 ${STREAK_NEEDED}번 연달아 서버로 돌아올 때까지 본다.
status  걸려 있는 route와 두 호스트의 지금 응답을 보여 준다.

토큰: ~/${TOKEN_FILE.join("/")} (권한 600). Cloudflare API 토큰 권한은
Account > Workers Scripts > Edit, Zone(acttub.com) > Workers Routes > Edit, Zone > Zone > Read.`;

/** 시간대가 없는 시각은 기기마다 다르게 읽혀 받지 않는다. */
export function parseUntil(value) {
  if (value === undefined) return null;
  if (!/(Z|[+-]\d\d:?\d\d)$/.test(value) || Number.isNaN(Date.parse(value))) {
    throw new Error(`--until 은 시간대가 붙은 ISO 8601 시각이어야 한다(예: 2026-12-02T03:00+09:00): ${value}`);
  }
  return value;
}

export async function readToken(path, fs = { readFile, stat }) {
  const { mode } = await fs.stat(path).catch((error) => {
    throw error.code === "ENOENT" ? new Error(`토큰 파일이 없다: ${path} (권한 600으로 만든다)`) : error;
  });
  if ((mode & 0o077) !== 0) throw new Error(`${path} 권한이 ${(mode & 0o777).toString(8)}이다. chmod 600 으로 줄인다.`);
  const token = (await fs.readFile(path, "utf8")).trim();
  if (!token) throw new Error(`${path} 가 비어 있다.`);
  return token;
}

/** Worker 올리기 요청 본문. 문구·시각은 Worker 환경 변수(plain_text)로 싣는다. 빈 값은 싣지 않아 Worker 기본값을 쓴다. */
export function uploadForm(code, { message, until }) {
  const bindings = [];
  if (message) bindings.push({ type: "plain_text", name: "MAINTENANCE_MESSAGE", text: message });
  if (until) bindings.push({ type: "plain_text", name: "MAINTENANCE_UNTIL", text: until });
  const form = new FormData();
  const metadata = { main_module: "worker.mjs", compatibility_date: COMPATIBILITY_DATE, bindings };
  form.append("metadata", new Blob([JSON.stringify(metadata)], { type: "application/json" }));
  form.append("worker.mjs", new Blob([code], { type: "application/javascript+module" }), "worker.mjs");
  return form;
}

/** 같은 pattern에 다른 Worker가 걸려 있으면 건드리지 않는다. */
export function planRoute(routes, pattern) {
  const same = routes.filter((r) => r.pattern === pattern);
  if (same.some((r) => r.script === SCRIPT_NAME)) return { action: "keep" };
  if (same.length > 0) return { action: "conflict", script: same[0].script };
  return { action: "create" };
}

/** 응답 하나를 점검(Worker)·서버·오류로 가른다. */
export function classify(kind, { status, text }) {
  if (status !== 503) return "server";
  if (kind === "api") {
    try {
      return JSON.parse(text).detail === "maintenance" ? "maintenance" : "server";
    } catch {
      return "server";
    }
  }
  return text.includes(PAGE_MARKER) ? "maintenance" : "server";
}

const LABEL = { maintenance: "점검", server: "서버", error: "연결 실패" };

async function probeOne(fetchImpl, kind, url) {
  try {
    const res = await fetchImpl(url, { redirect: "manual", headers: { "cache-control": "no-cache" } });
    const result = { status: res.status, text: await res.text() };
    return { ...result, verdict: classify(kind, result) };
  } catch (error) {
    return { status: 0, text: String(error), verdict: "error" };
  }
}

/** API(/v2)와 첫 페이지에 한 번씩 요청한다. /v2 경로는 서버에 없어도 된다. 서버는 클라이언트 헤더가 없어 426으로 답한다. */
export async function probe(fetchImpl, host) {
  const [api, page] = await Promise.all([
    probeOne(fetchImpl, "api", `https://${host}/v2/maintenance-check`),
    probeOne(fetchImpl, "page", `https://${host}/`),
  ]);
  return { api, page };
}

const describe = ({ api, page }) =>
  `API ${api.status} ${LABEL[api.verdict]} · 페이지 ${page.status} ${LABEL[page.verdict]}`;

/** 두 응답이 모두 want가 되는 회차가 STREAK_NEEDED번 이어지면 true. 퍼지는 동안 섞여 나오는 것도 그대로 찍는다. */
export async function waitUntil(want, host, deps) {
  const deadline = deps.now() + PROBE_TIMEOUT_MS;
  let streak = 0;
  for (;;) {
    const result = await probe(deps.fetch, host);
    streak = result.api.verdict === want && result.page.verdict === want ? streak + 1 : 0;
    const clock = new Date(deps.now()).toISOString().slice(11, 19);
    deps.log(`${clock}  ${describe(result)}  (연속 ${streak}/${STREAK_NEEDED})`);
    if (streak >= STREAK_NEEDED) return true;
    if (deps.now() >= deadline) return false;
    await deps.sleep(PROBE_INTERVAL_MS);
  }
}

function cloudflare(token, fetchImpl) {
  return async (method, path, body) => {
    const init = { method, headers: { authorization: `Bearer ${token}` } };
    if (body instanceof FormData) init.body = body;
    else if (body !== undefined) {
      init.body = JSON.stringify(body);
      init.headers["content-type"] = "application/json";
    }
    const res = await fetchImpl(`${CF_API}${path}`, init);
    const json = await res.json().catch(() => ({}));
    if (!res.ok || !json.success) {
      const errors = (json.errors ?? []).map((e) => `${e.code} ${e.message}`).join(", ");
      throw new Error(`Cloudflare ${method} ${path} 실패(${res.status}): ${errors || "본문 없음"}`);
    }
    return json.result;
  };
}

async function zoneOf(cf) {
  const [zone] = await cf("GET", `/zones?name=${ZONE}`);
  if (!zone) throw new Error(`토큰으로 ${ZONE} 영역을 볼 수 없다. Zone > Zone > Read 권한을 확인한다.`);
  return { zoneId: zone.id, accountId: zone.account.id };
}

async function turnOn(env, { message, until }, deps) {
  const host = HOSTS[env];
  const pattern = `${host}/*`;
  const cf = cloudflare(await deps.token(), deps.fetch);
  const { zoneId, accountId } = await zoneOf(cf);
  const plan = planRoute(await cf("GET", `/zones/${zoneId}/workers/routes`), pattern);
  if (plan.action === "conflict") throw new Error(`${pattern} 에 다른 Worker(${plan.script})가 걸려 있다. 손대지 않고 멈춘다.`);
  await cf("PUT", `/accounts/${accountId}/workers/scripts/${SCRIPT_NAME}`, uploadForm(await deps.workerCode(), { message, until }));
  deps.log(`Worker ${SCRIPT_NAME} 올림 (문구: ${message ?? "기본"}, 예정 시각: ${until ?? "없음"})`);
  if (plan.action === "create") {
    await cf("POST", `/zones/${zoneId}/workers/routes`, { pattern, script: SCRIPT_NAME });
    deps.log(`route ${pattern} 걸음`);
  } else {
    deps.log(`route ${pattern} 는 이미 걸려 있다`);
  }
  const ok = await waitUntil("maintenance", host, deps);
  deps.log(ok ? `점검 켜짐: ${host}` : `${PROBE_TIMEOUT_MS / 1000}초 안에 점검 응답으로 바뀌지 않았다. route와 응답을 확인한다.`);
  return ok;
}

async function turnOff(env, { force }, deps) {
  const host = HOSTS[env];
  const pattern = `${host}/*`;
  const health = await probeOne(deps.fetch, "health", `https://${host}/health`);
  const healthy = health.status === 200 && /"status"\s*:\s*"ok"/.test(health.text);
  deps.log(`/health ${health.status} ${healthy ? "정상" : "비정상"}`);
  if (!healthy && !force) {
    deps.log("서버가 아직 답하지 않아 route를 떼지 않는다. 서버를 확인하거나 --force 를 붙인다.");
    return false;
  }
  const cf = cloudflare(await deps.token(), deps.fetch);
  const { zoneId } = await zoneOf(cf);
  const ours = (await cf("GET", `/zones/${zoneId}/workers/routes`)).filter(
    (r) => r.pattern === pattern && r.script === SCRIPT_NAME,
  );
  for (const route of ours) await cf("DELETE", `/zones/${zoneId}/workers/routes/${route.id}`);
  deps.log(ours.length ? `route ${pattern} 뗌` : `route ${pattern} 는 걸려 있지 않다`);
  const ok = await waitUntil("server", host, deps);
  deps.log(ok ? `점검 꺼짐: ${host}` : `${PROBE_TIMEOUT_MS / 1000}초 안에 서버 응답으로 돌아오지 않았다.`);
  return ok;
}

async function showStatus(deps) {
  const cf = cloudflare(await deps.token(), deps.fetch);
  const { zoneId } = await zoneOf(cf);
  const ours = (await cf("GET", `/zones/${zoneId}/workers/routes`)).filter((r) => r.script === SCRIPT_NAME);
  deps.log(ours.length ? `걸린 route: ${ours.map((r) => r.pattern).join(", ")}` : "걸린 route 없음");
  for (const host of Object.values(HOSTS)) deps.log(`${host}  ${describe(await probe(deps.fetch, host))}`);
  return true;
}

export async function main(argv, deps) {
  let parsed;
  try {
    parsed = parseArgs({
      args: argv,
      allowPositionals: true,
      options: { until: { type: "string" }, message: { type: "string" }, force: { type: "boolean" } },
    });
  } catch (error) {
    deps.log(`${error.message}\n\n${HELP}`);
    return 2;
  }
  const [command, env] = parsed.positionals;
  const needsEnv = command === "on" || command === "off";
  if (!["on", "off", "status"].includes(command) || (needsEnv && !(env in HOSTS))) {
    deps.log(HELP);
    return 2;
  }
  try {
    const { values } = parsed;
    let ok;
    if (command === "on") ok = await turnOn(env, { message: values.message?.trim() || null, until: parseUntil(values.until) }, deps);
    else if (command === "off") ok = await turnOff(env, { force: values.force === true }, deps);
    else ok = await showStatus(deps);
    return ok ? 0 : 1;
  } catch (error) {
    deps.log(error.message);
    return 1;
  }
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) {
  process.exitCode = await main(process.argv.slice(2), {
    fetch: globalThis.fetch,
    token: () => readToken(join(homedir(), ...TOKEN_FILE)),
    workerCode: () => readFile(new URL("./worker.mjs", import.meta.url), "utf8"),
    log: (line) => console.log(line),
    sleep: (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
    now: () => Date.now(),
  });
}

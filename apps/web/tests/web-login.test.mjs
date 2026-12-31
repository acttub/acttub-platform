// 웹 로그인(SOMA-834): 돌아갈 곳 우회 차단, 회원 만료 시 새 게스트를 만들지 않음.
import assert from "node:assert/strict";
import { beforeEach, test } from "node:test";

class MemoryStorage {
  #map = new Map();
  getItem(k) { return this.#map.has(k) ? this.#map.get(k) : null; }
  setItem(k, v) { this.#map.set(k, String(v)); }
  removeItem(k) { this.#map.delete(k); }
  clear() { this.#map.clear(); }
}
const target = new EventTarget();
globalThis.window = {
  localStorage: new MemoryStorage(),
  sessionStorage: new MemoryStorage(),
  location: { origin: "https://acttub.com", search: "" },
  addEventListener: (...a) => target.addEventListener(...a),
  removeEventListener: (...a) => target.removeEventListener(...a),
  dispatchEvent: (e) => target.dispatchEvent(e),
};
process.env.NEXT_PUBLIC_API_BASE_URL = "";

await import("./ts-module-loader.mjs");
const { logout, withdraw } = await import("../src/lib/api/v2/auth.ts");
const { safeNext } = await import("../src/features/auth/login-providers.ts");
const store = await import("../src/lib/auth/token-store.ts");
const { refreshAccessToken } = await import("../src/lib/auth/refresh.ts");
const { isLoginExpired } = await import("../src/lib/auth/login-expired.ts");

const json = (status, body) =>
  new Response(body === undefined ? "" : JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

beforeEach(() => {
  window.localStorage.clear();
  window.sessionStorage.clear();
  store.clearTokens();
});

test("돌아갈 곳: 역슬래시·제어문자·다른 출처·스킴은 /account 로 바꾼다", () => {
  const origin = "https://acttub.com";
  assert.equal(safeNext("/reading?x=1#a", origin), "/reading?x=1#a");
  for (const bad of ["/\\evil.com", "/\t/evil.com", "/%09/evil.com", "//evil.com", "https://evil.com", "javascript:alert(1)", "/\\/evil.com", ""]) {
    assert.equal(safeNext(bad, origin), "/account", bad);
  }
});

test("회원의 갱신이 거절되면 새 게스트를 만들지 않고 로그인 만료를 알린다", async () => {
  store.setMemberTokens({ access_token: "member-a", refresh_token: "member-r" }, { id: "u", email: null, status: "active" }, "google");
  const calls = [];
  globalThis.fetch = async (url) => {
    calls.push(String(url));
    return json(401, { detail: "invalid_refresh_token" });
  };
  await assert.rejects(refreshAccessToken("member-a"));
  assert.equal(store.isMemberSession(), false);
  assert.equal(store.getRefreshToken(), null);
  assert.equal(isLoginExpired(), true);
  assert.equal(calls.some((u) => u.endsWith("/v2/auth/guest")), false);
});

test("로그아웃은 서버가 실패해도, 탈퇴는 끝나면 이 브라우저의 토큰을 지운다", async () => {
  for (const [leave, answer] of [[() => logout().catch(() => {}), json(503, { detail: "unavailable" })], [withdraw, json(200, {})]]) {
    store.setMemberTokens({ access_token: "member-a", refresh_token: "member-r" }, { id: "u", email: null, status: "active" }, "google");
    globalThis.fetch = async () => answer;
    await leave();
    assert.equal(store.isMemberSession(), false);
    assert.equal(store.getAccessToken(), null);
  }
});

test("토큰을 바꾸면 같은 탭에도 알린다", () => {
  let n = 0;
  const off = store.subscribeAuthChange(() => { n += 1; });
  store.setTokens({ access_token: "a", refresh_token: "r" });
  store.clearTokens();
  off();
  assert.equal(n, 2);
});

test("앞 회원의 로그아웃이 뒤늦게 끝나도 다음 회원의 토큰은 지우지 않는다", async () => {
  const { tokenPair } = await import("./fixtures/account-token.mjs");
  store.setTokens(tokenPair("previous"));
  const late = Promise.withResolvers();
  globalThis.fetch = () => late.promise;
  const pending = logout().catch(() => {});
  store.setTokens(tokenPair("next"));
  late.resolve(json(200, {}));
  await pending;
  assert.equal(store.sessionOwner(), "next");
});

// 웹 로그인 리뷰 반영(SOMA-834): 돌아갈 곳 우회 차단, 게스트 이관 실패 시 보관본 유지, 회원 만료 시 새 게스트를 만들지 않음.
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
const { tokenPair } = await import("./fixtures/account-token.mjs");
const { logout, withdraw } = await import("../src/lib/api/v2/auth.ts");
const { safeNext } = await import("../src/features/auth/login-providers.ts");
const carry = await import("../src/features/auth/carry-guest.ts");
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

/** 로그인 화면이 토큰을 저장하는 순서 그대로다(auth-flow 의 storeSession). */
function login(pair) {
  carry.backupGuestBeforeLogin(pair);
  store.setMemberTokens(pair, { id: "", email: null, status: "active" }, "google");
}

/** 게스트 연습이 있는 브라우저에서 로그인했지만 옮기지 못했다. */
async function loginWithFailedCarry(pair) {
  store.clearTokens();
  store.setTokens(tokenPair("guest"));
  login(pair);
  globalThis.fetch = async () => json(503, { detail: "unavailable" });
  assert.equal(await carry.redeemGuestCarry(), "failed");
}

/** 옮기기가 되는 서버. 받은 요청을 돌려준다. */
function serveCarry() {
  const calls = [];
  globalThis.fetch = async (url) => {
    calls.push(String(url));
    return String(url).endsWith("/v2/guest/transfer-code") ? json(201, { code: "654321", expires_in: 600 }) : json(201, { moved: true });
  };
  return calls;
}

test("게스트 이관이 실패하면 보관본이 남고 다시 옮길 수 있다", async () => {
  const guest = tokenPair("guest");
  const member = tokenPair("member-1");
  store.setTokens(guest);
  login(member);

  globalThis.fetch = async (url) => {
    if (String(url).endsWith("/v2/guest/transfer-code")) return json(201, { code: "123456", expires_in: 600 });
    return json(403, { detail: "profile_required" });
  };
  assert.equal(await carry.redeemGuestCarry(), "failed");

  const seen = [];
  globalThis.fetch = async (url, init) => {
    seen.push({ url: String(url), auth: new Headers(init?.headers).get("Authorization") });
    if (String(url).endsWith("/v2/guest/transfer-code")) return json(201, { code: "654321", expires_in: 600 });
    return json(201, { moved: true });
  };
  assert.equal(await carry.redeemGuestCarry(), "moved");
  assert.equal(seen[0].auth, `Bearer ${guest.access_token}`);
  assert.equal(seen[1].auth, `Bearer ${member.access_token}`);
  assert.equal(await carry.redeemGuestCarry(), "none");
});

test("로그아웃하거나 탈퇴하면 옮기지 못한 게스트 연습이 다음 회원에게 가지 않는다", async () => {
  for (const leave of [logout, withdraw]) {
    await loginWithFailedCarry(tokenPair("member-1"));
    globalThis.fetch = async () => json(200, {});
    await leave();
    assert.equal(window.localStorage.getItem(store.GUEST_BACKUP_KEY), null);

    login(tokenPair("member-2"));
    const calls = serveCarry();
    assert.equal(await carry.redeemGuestCarry(), "none");
    assert.deepEqual(calls, []);
  }
});

test("로그인이 풀린 뒤 다른 회원이 로그인하면 옮기지 못한 게스트 연습을 옮기지 않고 지운다", async () => {
  await loginWithFailedCarry(tokenPair("member-1"));
  store.clearTokens();

  login(tokenPair("member-2"));
  const calls = serveCarry();
  assert.equal(await carry.redeemGuestCarry(), "none");
  assert.deepEqual(calls, []);
  assert.equal(window.localStorage.getItem(store.GUEST_BACKUP_KEY), null);
});

test("로그인이 풀린 뒤 같은 회원이 다시 로그인하면 옮기지 못한 게스트 연습을 옮긴다", async () => {
  await loginWithFailedCarry(tokenPair("member-1"));
  store.clearTokens();

  login(tokenPair("member-1", 2));
  serveCarry();
  assert.equal(await carry.redeemGuestCarry(), "moved");
});

test("주인을 적지 않은 옛 보관본은 옮기지 않고 지운다", async () => {
  window.localStorage.setItem("acttub.web.guest_backup", JSON.stringify(tokenPair("guest")));
  login(tokenPair("member-1"));
  const calls = serveCarry();
  assert.equal(await carry.redeemGuestCarry(), "none");
  assert.deepEqual(calls, []);
  assert.equal(window.localStorage.getItem("acttub.web.guest_backup"), null);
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

test("토큰을 바꾸면 같은 탭에도 알린다", () => {
  let n = 0;
  const off = store.subscribeAuthChange(() => { n += 1; });
  store.setTokens({ access_token: "a", refresh_token: "r" });
  store.clearTokens();
  off();
  assert.equal(n, 2);
});

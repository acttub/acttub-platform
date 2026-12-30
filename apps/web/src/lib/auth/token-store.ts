import { browserStorage } from "../browser-storage";

export type AuthUser = {
  id: string;
  email: string | null;
  status: "active" | "deactivated";
  /** 프로필 이름. 로그인 직후 /v2/me 로 채우며, 상단 메뉴의 「<이름> 님」이 읽는다. */
  name?: string | null;
};

export type TokenPair = {
  access_token: string;
  refresh_token: string;
};

// 이 자리의 토큰은 게스트의 것이거나, /login 으로 로그인한 회원의 것이다(account.login 웹 로그인,
// SOMA-834). 회원이면 MEMBER_KEY 가 함께 있다. 0.1.0 이전 웹 로그인이 쓰던 옛 키는 아래에서 지운다.
const ACCESS_KEY = "acttub.guest.access_token";
export const REFRESH_KEY = "acttub.guest.refresh_token";
const USER_KEY = "acttub.guest.user";
// 지금 토큰이 회원의 것인지와 로그인한 제공자. 토큰과 같이 생기고 같이 지워진다(clearTokens).
const MEMBER_KEY = "acttub.web.member_provider";

// 로그인하면서 회원 계정으로 옮기지 못한 게스트의 토큰(features/auth/carry-guest). 로그아웃하면 지운다.
export const GUEST_BACKUP_KEY = "acttub.web.guest_backup";

// 0.1.0 이전 웹 로그인이 남긴 것. 배포 뒤 웹 세션은 끝나고 자료는 계정에 그대로 있다.
const LEGACY_KEYS = [
  "acttub.access_token",
  "acttub.refresh_token",
  "acttub.user",
  "acttub.pending_consents",
  "acttub.accepted_privacy_version",
  "acttub.display_names",
];

// 토큰은 언제나 저장소에서 읽는다. 메모리에 따로 들고 있으면 다른 탭이 방금 바꾼 토큰을 늦게 알아
// 이미 쓴 리프레시 토큰을 다시 보내고, 서버는 그것을 탈취로 보고 모든 기기의 로그인을 끊는다.
const store = () => browserStorage("localStorage");

// 같은 탭에서 토큰이 바뀐 것을 알리는 이벤트. storage 이벤트는 바꾼 탭에는 오지 않는다.
export const AUTH_CHANGE_EVENT = "acttub:auth-change";

function announce(): void {
  if (typeof window === "undefined") return;
  // jsdom 같은 환경에서는 그 창의 Event 로 만들어야 받는다.
  const EventCtor = (window as unknown as { Event?: typeof Event }).Event ?? (typeof Event === "undefined" ? undefined : Event);
  if (!EventCtor || typeof window.dispatchEvent !== "function") return;
  try {
    window.dispatchEvent(new EventCtor(AUTH_CHANGE_EVENT));
  } catch {
    // 알림은 화면 갱신용이다. 못 보내도 토큰 저장은 이미 끝났다.
  }
}

/** 회원·게스트 상태가 바뀌면(이 탭이든 다른 탭이든) 부른다. useSyncExternalStore 의 subscribe 로 쓴다. */
export function subscribeAuthChange(onChange: () => void): () => void {
  window.addEventListener("storage", onChange);
  window.addEventListener(AUTH_CHANGE_EVENT, onChange);
  return () => {
    window.removeEventListener("storage", onChange);
    window.removeEventListener(AUTH_CHANGE_EVENT, onChange);
  };
}

export function getAccessToken(): string | null {
  return store().getItem(ACCESS_KEY);
}

export function getRefreshToken(): string | null {
  return store().getItem(REFRESH_KEY);
}

/** 토큰의 계정 번호(JWT 의 sub). 못 읽으면 빈 문자열. 화면이 주인을 가릴 때만 쓰고, 믿을지는 서버가 정한다. */
export function tokenOwner(token: string): string {
  try {
    const claims = JSON.parse(atob(token.split(".")[1].replace(/-/g, "+").replace(/_/g, "/"))) as { sub?: unknown };
    return typeof claims.sub === "string" ? claims.sub : "";
  } catch {
    return "";
  }
}

/** 지금 세션의 계정 번호. 세션이 없으면 null. 토큰이 새것으로 바뀌어도 같고, 다른 사람이 로그인하면 달라진다. */
export function sessionOwner(): string | null {
  const refresh = getRefreshToken();
  return refresh ? tokenOwner(refresh) : null;
}

export function getStoredUser(): AuthUser | null {
  const raw = store().getItem(USER_KEY);
  if (!raw) return null;
  try {
    return JSON.parse(raw) as AuthUser;
  } catch {
    return null;
  }
}

export function setTokens(pair: TokenPair, user?: AuthUser): void {
  store().setItem(ACCESS_KEY, pair.access_token);
  store().setItem(REFRESH_KEY, pair.refresh_token);
  if (user) store().setItem(USER_KEY, JSON.stringify(user));
  announce();
}

export function clearTokens(): void {
  for (const key of [ACCESS_KEY, REFRESH_KEY, USER_KEY, MEMBER_KEY]) store().removeItem(key);
  announce();
}

/** 사람이 스스로 세션을 끝냈다(로그아웃·탈퇴). 다음 사람에게 앞사람의 게스트 연습이 옮겨지지 않게 보관본도 지운다. */
export function forgetSession(): void {
  store().removeItem(GUEST_BACKUP_KEY);
  clearTokens();
}

/** 방금 로그인한 회원의 토큰을 게스트 자리에 넣는다. 게스트 토큰은 덮인다. */
export function setMemberTokens(pair: TokenPair, user: AuthUser, provider: string): void {
  store().setItem(MEMBER_KEY, provider);
  setTokens(pair, user);
}

/** 상단 메뉴에 보일 이름. 회원이 아니거나 아직 모르면 빈 문자열(useSyncExternalStore 가 값을 비교하므로 문자열로 준다). */
export function memberName(): string {
  if (!isMemberSession()) return "";
  return getStoredUser()?.name?.trim() ?? "";
}

/** 로그인한 제공자(google·naver…). 회원 세션이 아니면 null. */
export function memberProvider(): string | null {
  if (!getRefreshToken()) return null;
  return store().getItem(MEMBER_KEY);
}

export function isMemberSession(): boolean {
  return memberProvider() !== null;
}

/** 이 브라우저에 게스트가 있는지. 리프레시 토큰이 곧 그 게스트에 닿는 유일한 길이다. */
export function hasGuestSession(): boolean {
  return Boolean(getRefreshToken());
}

for (const key of LEGACY_KEYS) store().removeItem(key);

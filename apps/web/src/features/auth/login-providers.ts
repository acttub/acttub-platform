import { restoreSignupUtm, signupUtm, type SignupUtm } from "@/lib/analytics/signup-utm";
import type { LoginInput } from "@/lib/api/v2/auth";
import { browserStorage, storedJson } from "@/lib/browser-storage";

// 웹에서 쓸 수 있는 로그인 제공자(SOMA-834, 카카오 SOMA-1448). 서버가 켜 둔 제공자 중 웹 설정이 있는 것만 그린다.
// 애플은 웹 흐름이 아직 없어 웹에는 없다. 아래 TODO 자리에 붙인다.

/** 구글 웹 OAuth 클라이언트. 서버(GOOGLE_OAUTH_CLIENT_ID)가 이 값을 audience 로 검증한다. */
export const GOOGLE_WEB_CLIENT_ID =
  process.env.NEXT_PUBLIC_GOOGLE_WEB_CLIENT_ID ?? "462651930952-625pcnhrjib79r7990fqsdqhsterdij2.apps.googleusercontent.com";

/** 네이버 Client ID. 비어 있으면 네이버 버튼을 그리지 않는다. */
const NAVER_WEB_CLIENT_ID = process.env.NEXT_PUBLIC_NAVER_CLIENT_ID ?? "";

/** 카카오 REST API 키(공개값). 비어 있으면 카카오 버튼을 그리지 않는다. 서버 KAKAO_WEB_CLIENT_ID 와 같은 값이다. */
const KAKAO_WEB_CLIENT_ID = process.env.NEXT_PUBLIC_KAKAO_CLIENT_ID ?? "";

export const NAVER_AUTHORIZE_URL = "https://nid.naver.com/oauth2/authorize";
export const KAKAO_AUTHORIZE_URL = "https://kauth.kakao.com/oauth/authorize";

/**
 * 인가 코드로 돌아오는 제공자(code + PKCE S256, 서버가 코드를 교환한다). 돌아오는 자리는 앱용 /auth/naver/callback 과 다른 웹 전용 경로다 —
 * 그쪽은 앱 스킴으로 넘긴다. `pendingKey` 가 제공자마다 달라 나갔다 오는 동안 두는 값이 섞이지 않는다.
 *
 * 네이버는 OIDC 경로라 scope=openid 가 있어야 ID 토큰이 나온다. 카카오는 scope 를 보내지 않는다: 카카오는 scope 에 적은 동의항목만
 * 새로 동의받고(문서의 「동의항목 추가 동의 요청」), 콘솔에서 OpenID Connect 를 켜 두면 scope 없이도 ID 토큰을 함께 주므로
 * 동의 화면은 콘솔 설정을 따르는 앱 로그인(SDK, scope 없음)과 같다.
 */
const REDIRECT_PROVIDERS = {
  naver: {
    clientId: NAVER_WEB_CLIENT_ID,
    authorizeUrl: NAVER_AUTHORIZE_URL,
    callbackPath: "/auth/naver/web",
    pendingKey: "acttub.web.naver_pending",
    scope: "openid",
    failure: "네이버 로그인을 마치지 못했어요.",
  },
  kakao: {
    clientId: KAKAO_WEB_CLIENT_ID,
    authorizeUrl: KAKAO_AUTHORIZE_URL,
    callbackPath: "/auth/kakao/web",
    pendingKey: "acttub.web.kakao_pending",
    scope: null,
    failure: "카카오 로그인을 마치지 못했어요.",
  },
} as const;

export type RedirectProvider = keyof typeof REDIRECT_PROVIDERS;
export type WebProvider = "google" | RedirectProvider;

// TODO(SOMA-834 후속): 애플 웹 로그인. Services ID 와 리다이렉트 등록이 필요하다. 그때까지 애플 버튼은 그리지 않는다.

/**
 * 서버 순서를 따르되(앱 로그인 화면과 같은 순서) 웹에서 쓸 수 있는 것만 남긴다. 카카오가 있으면 맨 앞에 둔다.
 */
export function webProviders(
  server: string[],
  env = { google: GOOGLE_WEB_CLIENT_ID, naver: NAVER_WEB_CLIENT_ID, kakao: KAKAO_WEB_CLIENT_ID },
): WebProvider[] {
  const usable = server.filter(
    (p): p is WebProvider => (p === "google" || p === "naver" || p === "kakao") && Boolean(env[p]),
  );
  return usable.includes("kakao") ? ["kakao", ...usable.filter((p) => p !== "kakao")] : usable;
}

/**
 * 버튼 배치. 처음 버튼이 큰 버튼이고 `folded` 는 「다른 방법으로」 뒤에 둔다.
 * 카카오가 없으면 처음 하나만 보인다(예전 그대로). 카카오가 있으면 버튼이 둘일 때는 접지 않고, 셋 이상이어도 카카오와 구글은
 * 보인다 — 구글로 가입한 회원이 많아 구글이 접히면 헷갈리기 때문이다.
 */
export function providerLayout(providers: WebProvider[]): { shown: WebProvider[]; folded: WebProvider[] } {
  if (!providers.includes("kakao")) return { shown: providers.slice(0, 1), folded: providers.slice(1) };
  const shown = providers.length <= 2 ? providers : providers.filter((p) => p === "kakao" || p === "google");
  return { shown, folded: providers.filter((p) => !shown.includes(p)) };
}

const NEXT_KEY = "acttub.web.login_next";
const tab = () => browserStorage("sessionStorage");

/** 제공자에 다녀오는 동안 이 탭에 두는 값. `utm` 은 가입 요청에 실을 광고 표시 값이다. */
type Pending = { verifier: string; state: string; redirectUri: string; utm: SignupUtm | null };

function base64Url(bytes: Uint8Array): string {
  return btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

/** 인가 주소. 돌아올 때 필요한 값은 나가기 직전에 이 탭의 sessionStorage 에 두고, 돌아오면 지운다. */
async function authorizeUrl(provider: RedirectProvider, origin: string): Promise<string> {
  const config = REDIRECT_PROVIDERS[provider];
  const verifier = base64Url(crypto.getRandomValues(new Uint8Array(32)));
  const state = base64Url(crypto.getRandomValues(new Uint8Array(16)));
  const challenge = base64Url(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier))));
  const redirectUri = `${origin}${config.callbackPath}`;
  const pending: Pending = { verifier, state, redirectUri, utm: signupUtm() };
  tab().setItem(config.pendingKey, JSON.stringify(pending));
  const query = new URLSearchParams({
    response_type: "code",
    client_id: config.clientId,
    redirect_uri: redirectUri,
    state,
    ...(config.scope ? { scope: config.scope } : {}),
    code_challenge: challenge,
    code_challenge_method: "S256",
  });
  return `${config.authorizeUrl}?${query.toString()}`;
}

/** 돌아온 주소를 로그인 요청으로 바꾼다. 나갈 때 둔 값과 맞지 않으면 화면에 보일 말을 준다. */
function takeLogin(provider: RedirectProvider, search: string): LoginInput | string {
  const config = REDIRECT_PROVIDERS[provider];
  const answer = new URLSearchParams(search);
  const pending = storedJson<Pending>("sessionStorage", config.pendingKey);
  tab().removeItem(config.pendingKey);
  restoreSignupUtm(pending?.utm);
  const code = answer.get("code");
  if (!pending || !code || answer.get("state") !== pending.state) {
    return answer.get("error") ? config.failure : "로그인 정보가 맞지 않아요. 다시 시도해 주세요.";
  }
  const { verifier, redirectUri, state } = pending;
  return { provider, authorization_code: code, code_verifier: verifier, redirect_uri: redirectUri, state };
}

export const naverAuthorizeUrl = (origin: string) => authorizeUrl("naver", origin);
export const kakaoAuthorizeUrl = (origin: string) => authorizeUrl("kakao", origin);
export const takeNaverLogin = (search: string) => takeLogin("naver", search);
export const takeKakaoLogin = (search: string) => takeLogin("kakao", search);

/** 로그인 뒤 돌아갈 곳. 같은 사이트 경로만 받는다. */
export function safeNext(value: string | null | undefined, origin?: string): string {
  const fallback = "/account";
  if (!value || !value.startsWith("/")) return fallback;
  // 역슬래시·제어문자는 브라우저가 "//" 로 읽어 밖의 사이트로 보낼 수 있다(/\evil.com, /%09/evil.com).
  if (/[\\\u0000-\u001f\u007f]/.test(value) || /%(0[0-9a-f]|1[0-9a-f]|7f|5c)/i.test(value)) return fallback;
  const base = origin ?? (typeof window === "undefined" ? "https://acttub.com" : window.location.origin);
  try {
    const url = new URL(value, base);
    if (url.origin !== new URL(base).origin) return fallback;
    if (url.pathname.startsWith("//")) return fallback;
    return `${url.pathname}${url.search}${url.hash}`;
  } catch {
    return fallback;
  }
}

export function rememberNext(next: string): void {
  tab().setItem(NEXT_KEY, safeNext(next));
}

/** 지우지 않고 읽는다(다시 로그인할 때 next 를 지키려고). */
export function peekNext(): string {
  return safeNext(tab().getItem(NEXT_KEY));
}

export function takeNext(): string {
  const value = tab().getItem(NEXT_KEY);
  tab().removeItem(NEXT_KEY);
  return safeNext(value);
}

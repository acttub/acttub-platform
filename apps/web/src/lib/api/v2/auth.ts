import type { SignupUtm } from "../../analytics/signup-utm";
import { send } from "../../auth/auth-request";
import { clearTokens, getRefreshToken, sessionOwner, type TokenPair } from "../../auth/token-store";
import { apiData } from "./client";
import { responseError } from "./errors";
import type { LoginResponse, MeResponse, SignupDecision } from "./types";

/**
 * 웹 회원 로그인(account.login, SOMA-834). 앱과 같은 POST /v2/auth/login·signup 을 쓴다.
 * 로그인 전에는 세션이 없으므로 공용 클라이언트(게스트 갱신·동의 시트)를 거치지 않고 직접 부른다.
 */
export type LoginInput =
  | { provider: "google"; id_token: string }
  | { provider: "naver" | "kakao"; authorization_code: string; code_verifier: string; redirect_uri: string; state: string };

export type Me = MeResponse;

async function post<T>(path: string, body: unknown): Promise<T> {
  const { response, payload } = await send(path, { method: "POST", body }, "로그인");
  if (!response.ok) throw responseError(response, payload);
  return payload as T;
}

/** 서버에서 켜 둔 제공자. 웹은 이 중 웹에서 쓸 수 있는 것만 그린다. */
export async function fetchProviders(signal?: AbortSignal): Promise<string[]> {
  const { providers } = await apiData<{ providers: string[] }>("/v2/auth/providers", { auth: false, signal });
  return Array.isArray(providers) ? providers : [];
}

export function login(input: LoginInput): Promise<LoginResponse> {
  return post("/v2/auth/login", input);
}

/**
 * 가입 동의 제출. 통과하는 순간 계정이 생긴다. 만 14세 확인은 화면에서 받은 뒤에만 부른다. 광고 표시 값은
 * 계정과 한 번에 저장된다 — 따로 보내면 가입 직후 화면을 떠난 사람의 출처를 잃는다.
 */
export function signup(signupToken: string, decisions: SignupDecision[], utm: SignupUtm | null): Promise<TokenPair> {
  return post("/v2/auth/signup", { signup_token: signupToken, decisions, age_confirmed: true, ...(utm ? { utm } : {}) });
}

export function fetchMe(signal?: AbortSignal): Promise<Me> {
  return apiData("/v2/me", { consentPrompt: false, signal });
}

/** 로그아웃: 서버에서 이 리프레시 토큰을 끊고 브라우저 토큰을 지운다. 서버가 실패해도 브라우저는 지운다. */
export async function logout(): Promise<void> {
  const owner = sessionOwner();
  const refresh = getRefreshToken();
  try {
    if (refresh) {
      const body = { refresh_token: refresh };
      await apiData("/v2/auth/logout", { method: "POST", body, consentPrompt: false });
    }
  } finally {
    if (sessionOwner() === owner) clearTokens();
  }
}

/** 회원 탈퇴(DELETE /v2/me). 다시 불러도 같은 응답이다. 끝나면 브라우저 토큰을 지운다. */
export async function withdraw(): Promise<void> {
  await apiData("/v2/me", { method: "DELETE", consentPrompt: false });
  clearTokens();
}

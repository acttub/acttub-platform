import { send, type Answer } from "../../auth/auth-request";
import { refreshAccessToken } from "../../auth/refresh";
import { clearTokens, getAccessToken, hasGuestSession, sessionOwner } from "../../auth/token-store";
import { askConsent } from "./consent-prompt";
import { ApiError, responseError } from "./errors";
import type { ConsentDocument } from "./types";

type ApiFetchOptions = {
  method?: string;
  body?: unknown;
  signal?: AbortSignal;
  auth?: boolean;
  /** false 면 403 consent_required 에 시트를 띄우지 않고 그대로 던진다. */
  consentPrompt?: boolean;
};

// 한 요청이 시트를 띄우는 횟수. 결정하는 사이 새 판이 나오면 한 번 더 묻고, 그래도
// 막히면 403 을 돌려준다 — 끝없이 되묻지 않는다.
const MAX_CONSENT_PROMPTS = 2;

/** 403 이 말한 사유. consent_required 에는 빠진 문서 목록이 함께 온다. */
function refusalOf({ response, payload }: Answer) {
  type Refusal = { detail?: unknown; pending_consents?: ConsentDocument[] };
  return response.status === 403 ? (payload as Refusal | null | undefined) : undefined;
}

async function sendWithSession(path: string, options: ApiFetchOptions): Promise<Answer> {
  if (options.auth === false) return send(path, options);
  // 로그인하지 않았으면 서버에 가지 않고 401 로 답한다.
  if (!hasGuestSession()) throw new ApiError(401, "guest_session_required", "guest_session_required");

  const owner = sessionOwner();
  function checkSession() {
    options.signal?.throwIfAborted();
    if (sessionOwner() !== owner) throw new DOMException("Session changed", "AbortError");
  }
  const token = getAccessToken();
  let answer = await send(path, { ...options, token });
  checkSession();
  if (answer.response.status === 401) {
    const renewed = await refreshAccessToken(token ?? undefined);
    if (!renewed) throw responseError(answer.response, answer.payload);
    checkSession();
    answer = await send(path, { ...options, token: renewed });
    checkSession();
  }

  // 닫힌 계정(탈퇴했거나 30일 뒤 파기된 게스트)의 남은 액세스 토큰. 갱신이 거절된 것과 같게 다룬다.
  if (refusalOf(answer)?.detail === "account_deactivated") clearTokens();
  return answer;
}

export async function apiFetch<T>(
  path: string,
  options: ApiFetchOptions = {},
): Promise<{ status: number; data: T }> {
  for (let prompts = 0; ; prompts += 1) {
    options.signal?.throwIfAborted();
    const answer = await sendWithSession(path, options);
    const { response, payload } = answer;
    if (response.ok) return { status: response.status, data: payload as T };

    // 게스트의 기능별 동의: 빠진 문서로 시트를 띄우고, 결정이 끝나면 같은 요청을 다시 보낸다.
    const { detail, pending_consents: pending } = refusalOf(answer) ?? {};
    const mayAsk = options.consentPrompt !== false && prompts < MAX_CONSENT_PROMPTS;
    const blocked = detail === "consent_required" && Array.isArray(pending) && pending.length > 0;
    if (!mayAsk || !blocked || (await askConsent(pending)) !== "decided") {
      throw responseError(response, payload);
    }
  }
}

/** 응답의 본문만 받는다. */
export async function apiData<T>(path: string, options?: ApiFetchOptions): Promise<T> {
  return (await apiFetch<T>(path, options)).data;
}

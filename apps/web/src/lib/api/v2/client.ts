import { ACTTUB_CLIENT, API_BASE_URL } from "../../config/env";
import { endGuestSession } from "../../auth/guest-session";
import { refreshAccessToken } from "../../auth/refresh";
import { parsePayload } from "../../auth/auth-request";
import { getAccessToken, hasGuestSession } from "../../auth/token-store";
import { askConsent } from "./consent-prompt";
import { ApiError, NetworkError, responseError } from "./errors";
import type { ConsentDocument } from "./types";

export type ApiFetchOptions = {
  method?: string;
  body?: unknown;
  headers?: HeadersInit;
  signal?: AbortSignal;
  auth?: boolean;
  /** false 면 403 consent_required 에 시트를 띄우지 않고 그대로 던진다. */
  consentPrompt?: boolean;
};

export type ApiResponse<T> = {
  status: number;
  data: T;
};

function apiUrl(path: string): string {
  return `${API_BASE_URL}${path}`;
}

/** 공용 클라이언트가 보내는 본문 — JSON 문자열 */
type RequestBody = string | undefined;

function serializeBody(body: unknown): RequestBody {
  return body === undefined ? undefined : JSON.stringify(body);
}

function requestHeaders(
  source: HeadersInit | undefined,
  body: RequestBody,
  accessToken: string | null,
  auth: boolean,
): Headers {
  const headers = new Headers(source);
  headers.set("X-Acttub-Client", ACTTUB_CLIENT);
  // 서버가 AI 답변과 동의 문서를 어느 말로 낼지 이 값으로 정한다 (SOMA-544).
  // 웹은 아직 한국어 화면뿐이라 한국어로 못박는다 — 브라우저가 보내는 값을 그대로 두면
  // 화면은 한국어인데 약관만 영어로 나오는 기기가 생긴다. 웹을 영어로 열 때 같이 푼다.
  headers.set("Accept-Language", "ko");
  if (typeof body === "string" && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  if (auth && accessToken) {
    headers.set("Authorization", `Bearer ${accessToken}`);
  }
  return headers;
}

async function fetchResponse(
  path: string,
  options: ApiFetchOptions,
  body: RequestBody,
  accessToken: string | null,
): Promise<Response> {
  const auth = options.auth ?? true;
  try {
    return await fetch(apiUrl(path), {
      method: options.method ?? "GET",
      body,
      headers: requestHeaders(options.headers, body, accessToken, auth),
      signal: options.signal,
    });
  } catch (error) {
    if (error instanceof TypeError) {
      throw new NetworkError("네트워크 요청에 실패했습니다.", { cause: error });
    }
    throw error;
  }
}

// 한 요청이 시트를 띄우는 횟수. 결정하는 사이 새 판이 나오면 한 번 더 묻고, 그래도
// 막히면 403 을 돌려준다 — 끝없이 되묻지 않는다.
const MAX_CONSENT_PROMPTS = 2;

/** 이 브라우저의 토큰. 로그인하지 않았으면 서버에 가지 않고 401 로 답한다. */
function sessionAccess(): string | null {
  if (hasGuestSession()) return getAccessToken();
  throw new ApiError(401, "guest_session_required", "guest_session_required");
}

/** 그 상태 코드로 온 응답의 사유 코드. 상태가 다르거나 본문에 코드가 없으면 null. */
function detailOf(
  response: Response,
  payload: unknown,
  status: number,
): string | null {
  if (response.status !== status) return null;
  if (payload === null || typeof payload !== "object") return null;
  const { detail } = payload as { detail?: unknown };
  return typeof detail === "string" ? detail : null;
}

/** 403 consent_required 에 함께 실려 오는 빠진 문서 목록. 다른 응답이면 null. */
function pendingConsents(
  response: Response,
  payload: unknown,
): ConsentDocument[] | null {
  if (response.status !== 403) return null;
  if (payload === null || typeof payload !== "object") return null;
  const { detail, pending_consents: pending } = payload as {
    detail?: unknown;
    pending_consents?: unknown;
  };
  if (detail !== "consent_required" || !Array.isArray(pending)) return null;
  return pending.length > 0 ? (pending as ConsentDocument[]) : null;
}

async function sendWithSession(
  path: string,
  options: ApiFetchOptions,
  body: RequestBody,
): Promise<{ response: Response; payload: unknown }> {
  const auth = options.auth ?? true;
  const failedAccess = auth ? sessionAccess() : null;

  let response = await fetchResponse(path, options, body, failedAccess);
  let payload = await parsePayload(response, "API");

  if (response.status === 401 && auth) {
    const renewedAccess = await refreshAccessToken(failedAccess ?? undefined);
    if (!renewedAccess) throw responseError(response, payload);

    response = await fetchResponse(path, options, body, renewedAccess);
    payload = await parsePayload(response, "API");
  }

  // 앱으로 옮겨졌거나 닫힌 계정(30일 뒤 파기된 게스트 등)의 남은 액세스 토큰. 갱신이 거절된 것과 같게 다룬다.
  const reason = detailOf(response, payload, 403);
  if (auth && (reason === "guest_transferred" || reason === "account_deactivated")) endGuestSession();
  return { response, payload };
}

export async function apiFetch<T>(
  path: string,
  options: ApiFetchOptions = {},
): Promise<ApiResponse<T>> {
  const body = serializeBody(options.body);

  for (let prompts = 0; ; prompts += 1) {
    const { response, payload } = await sendWithSession(path, options, body);
    if (response.ok) {
      return {
        status: response.status,
        data: payload as T,
      };
    }

    // 게스트의 기능별 동의: 빠진 문서로 시트를 띄우고, 결정이 끝나면 같은 요청을 다시 보낸다.
    const pending =
      options.consentPrompt === false ? null : pendingConsents(response, payload);
    if (
      !pending ||
      prompts >= MAX_CONSENT_PROMPTS ||
      (await askConsent(pending)) !== "decided"
    ) {
      throw responseError(response, payload);
    }
  }
}

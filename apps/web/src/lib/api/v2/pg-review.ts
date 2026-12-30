import { ACTTUB_CLIENT, API_BASE_URL } from "../../config/env";
import { parsePayload } from "../../auth/auth-request";
import { ApiError, NetworkError, responseError } from "./errors";

// PG 심사 전용 테스트 결제 API (SOMA-620). 계약은 /v2/pg-review/* 이다.
//
// ⚠ 공용 클라이언트(apiFetch)를 일부러 쓰지 않는다. 이 API 는 앱 계정이 아니라 심사 전용
//   HttpOnly 쿠키 세션으로만 인증한다. apiFetch 를 거치면 개인·게스트 JWT 를 자동으로 만들고
//   401 에 갱신·게스트 재생성까지 하므로, 심사용 로그인과 실제 앱 계정이 섞인다.
//   그래서 Authorization 을 붙이지 않고 401 도 다시 시도하지 않는다.
// ⚠ authKey·billingKey·카드 정보는 이 모듈이 만지지 않는다. 토스가 서버 콜백(/v2/pg-review/success)으로
//   보내고 Spring 이 처리한다. 브라우저는 결과의 안전한 요약만 읽는다.

export const PG_REVIEW_AMOUNT = 3900;

/** 화면에 보일 금액과 테스트 표시는 서버 값이 아니라 고정이다. */
const FIXED = { testOnly: true, amount: PG_REVIEW_AMOUNT } as const;

const CHECKOUT_FIELDS = ["clientKey", "customerKey", "successUrl", "failUrl"] as const;
export type PgReviewCheckout = Record<(typeof CHECKOUT_FIELDS)[number], string>;

const STATUSES = ["idle", "processing", "approved", "failed", "unknown"] as const;
export type PgReviewResult = {
  status: (typeof STATUSES)[number];
  testOnly: true;
  amount: number;
  orderId?: string;
  approvedAt?: string;
  errorCode?: string;
  message?: string;
};

/** 심사용 API 하나를 부른다. read 는 답에서 쓸 것만 꺼내고, 모양이 틀렸으면 null 을 준다. */
async function call<T>(
  path: string,
  read: (fields: Record<string, unknown>) => T | null,
  { method = "GET", body, signal }: { method?: string; body?: unknown; signal?: AbortSignal } = {},
): Promise<T> {
  const headers = new Headers({ "X-Acttub-Client": ACTTUB_CLIENT, "Accept-Language": "ko" });
  if (body !== undefined) headers.set("Content-Type", "application/json");
  let response: Response;
  try {
    response = await fetch(`${API_BASE_URL}/v2/pg-review${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      // 심사 전용 쿠키 세션. 같은 출처가 기본이고, 다른 출처 API 를 쓸 때만 쿠키가 필요하다.
      credentials: "include",
      cache: "no-store",
      signal,
    });
  } catch (error) {
    if (error instanceof TypeError) throw new NetworkError("심사용 결제 요청에 실패했습니다.", { cause: error });
    throw error;
  }
  const payload = await parsePayload(response, "심사용 결제");
  if (!response.ok) throw responseError(response, payload);
  const value = read(payload !== null && typeof payload === "object" ? { ...payload } : {});
  if (value === null) throw new ApiError(response.status, "malformed_response", "malformed_response");
  return value;
}

/** 그 상태 코드의 거절은 오류로 보지 않고 값을 준다. 다른 오류는 그대로 던진다. */
const unless =
  <T>(status: number, value: T) =>
  (error: unknown): T => {
    if (error instanceof ApiError && error.status === status) return value;
    throw error;
  };

/** 닫힌 환경(ACTTUB_PG_REVIEW_ENABLED=false)은 404 다. 오류가 아니라 "열려 있지 않음"이다. */
export function getPgReviewConfig(signal?: AbortSignal) {
  return call(
    "/config",
    ({ available, authenticated }) =>
      typeof available === "boolean" ? { available, authenticated: authenticated === true, ...FIXED } : null,
    { signal },
  ).catch(unless(404, { available: false, authenticated: false, ...FIXED }));
}

export async function loginPgReview(username: string, password: string): Promise<void> {
  await call("/login", (fields) => (fields.authenticated === true ? true : null), { method: "POST", body: { username, password } });
}

export function createPgReviewCheckout(): Promise<PgReviewCheckout> {
  const read = (fields: Record<string, unknown>) =>
    CHECKOUT_FIELDS.every((name) => typeof fields[name] === "string") ? (fields as PgReviewCheckout) : null;
  return call("/checkout", read, { method: "POST" });
}

export function getPgReviewResult(signal?: AbortSignal): Promise<PgReviewResult> {
  const text = (value: unknown) => (typeof value === "string" ? value : undefined);
  const read = (fields: Record<string, unknown>) => {
    const status = STATUSES.find((name) => name === fields.status);
    if (!status) return null;
    const { orderId, approvedAt, errorCode, message } = fields;
    return { status, ...FIXED, orderId: text(orderId), approvedAt: text(approvedAt), errorCode: text(errorCode), message: text(message) };
  };
  return call("/result", read, { signal });
}

/** 이미 끝난 세션(401)도 로그아웃한 것이다. */
export async function logoutPgReview(): Promise<void> {
  await call("/logout", () => true, { method: "POST" }).catch(unless(401, true));
}

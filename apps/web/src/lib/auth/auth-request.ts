import { NetworkError } from "../api/v2/errors";
import { ACTTUB_CLIENT, API_BASE_URL } from "../config/env";

export type Answer = { response: Response; payload: unknown };

/** 연결이 끊긴 것(TypeError)만 NetworkError 로 바꾼다. 취소와 기한 초과는 그대로 던진다. */
function networkError(message: string) {
  return (error: unknown): never => {
    throw error instanceof TypeError ? new NetworkError(message, { cause: error }) : error;
  };
}

/** 본문을 JSON 이면 값으로, 아니면 글자로, 비었으면 undefined 로 읽는다. */
export async function parsePayload(response: Response, what: string): Promise<unknown> {
  const text = await response
    .text()
    .catch(networkError(`${what} 응답을 읽는 중 네트워크 연결이 끊어졌습니다.`));
  if (!text) return undefined;
  try {
    return JSON.parse(text) as unknown;
  } catch {
    return text;
  }
}

/**
 * 서버에 한 번 묻고 본문까지 읽는다. 세션은 보지 않는다. 공용 클라이언트(apiFetch)도, 그 아래에서 도는 토큰 요청(로그인·
 * 가입·갱신)도 이것으로 보낸다 — 토큰 요청이 공용 클라이언트를 지나면 401 을 만나 갱신을 부르며 돌고 돈다.
 * `what` 은 연결이 끊겼을 때 오류에 남길 요청의 이름이다.
 */
export async function send(
  path: string,
  options: { method?: string; body?: unknown; token?: string | null; signal?: AbortSignal } = {},
  what?: string,
): Promise<Answer> {
  const { method = "GET", body, token, signal } = options;
  const headers = new Headers({
    "X-Acttub-Client": ACTTUB_CLIENT,
    // 서버가 AI 답변과 동의 문서를 어느 말로 낼지 이 값으로 정한다 (SOMA-544).
    // 웹은 아직 한국어 화면뿐이라 한국어로 못박는다 — 브라우저가 보내는 값을 그대로 두면
    // 화면은 한국어인데 약관만 영어로 나오는 기기가 생긴다. 웹을 영어로 열 때 같이 푼다.
    "Accept-Language": "ko",
  });
  if (body !== undefined) headers.set("Content-Type", "application/json");
  if (token) headers.set("Authorization", `Bearer ${token}`);
  const response = await fetch(`${API_BASE_URL}${path}`, {
    method,
    headers,
    signal,
    body: JSON.stringify(body),
  }).catch(networkError(`${what ?? "네트워크"} 요청에 실패했습니다.`));
  return { response, payload: await parsePayload(response, what ?? "API") };
}

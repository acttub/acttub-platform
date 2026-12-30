import { ACTTUB_CLIENT } from "../../config/env";
import { SERVER_API_ORIGIN } from "./public-entry";

// 웹 서버가 렌더할 때 공개 자료를 API 에 직접 묻는다. 답은 300초 동안 다시 쓴다(ISR).
// ⚠ 서버에서만 import 한다(SERVER_API_ORIGIN 이 내부 주소).

/** page.tsx 의 `revalidate` 는 Next 가 정적으로 읽어야 해서 같은 숫자를 그대로 적는다. */
export const SERVER_REVALIDATE_SECONDS = 300;

export type ServerFetchOptions = { fetcher?: typeof fetch; origin?: string };

/**
 * 404 면 null 이다. 그 밖의 실패(한도 초과·서버 오류·시간 초과·깨진 답)는 던진다 — 없는 것과 못 읽은 것을 부르는 쪽이
 * 가려야, 잠깐의 실패가 「없는 페이지」로 저장되지 않는다.
 */
export async function getServerJson<T = unknown>(
  path: string,
  { fetcher = fetch, origin = SERVER_API_ORIGIN }: ServerFetchOptions = {},
): Promise<T | null> {
  const response = await fetcher(`${origin}${path}`, {
    headers: { "X-Acttub-Client": ACTTUB_CLIENT, "Accept-Language": "ko" },
    next: { revalidate: SERVER_REVALIDATE_SECONDS },
    signal: AbortSignal.timeout(4000),
  });
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`${path} ${response.status}`);
  return response.json();
}

/**
 * 본문을 HTML 에 싣는 화면(/privacy·/terms)이 쓴다. 이미지를 구울 때와 개발할 때는 API 가 없어도 페이지가 만들어져야 해서
 * null 을 주고 브라우저가 받는다. 띄운 뒤에 못 받으면 던져서 Next 가 마지막으로 잘 만든 페이지를 계속 쓰게 한다.
 */
export function loadPageBody<T>(load: () => Promise<T | null>): Promise<T | null> {
  const missing = (cause: unknown = new Error("화면에 실을 본문이 API 답에 없다")) => {
    if (process.env.NODE_ENV === "production" && process.env.NEXT_PHASE !== "phase-production-build") throw cause;
    return null;
  };
  return load().then((body) => body ?? missing(), missing);
}

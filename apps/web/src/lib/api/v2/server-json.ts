import { ACTTUB_CLIENT } from "../../config/env";
import { SERVER_API_ORIGIN } from "./public-entry";

// 웹 서버가 렌더할 때 공개 자료를 API 에 직접 묻는다. 답은 300초 동안 다시 쓴다(ISR).
// ⚠ 서버에서만 import 한다(SERVER_API_ORIGIN 이 내부 주소).

/** page.tsx 의 `revalidate` 는 Next 가 정적으로 읽어야 해서 같은 숫자를 그대로 적는다. */
export const SERVER_REVALIDATE_SECONDS = 300;

export type ServerFetchOptions = { fetcher?: typeof fetch; origin?: string };

/** 200 이 아니거나 답을 못 읽으면 null 이다. */
export async function getServerJson(
  path: string,
  { fetcher = fetch, origin = SERVER_API_ORIGIN }: ServerFetchOptions = {},
): Promise<unknown> {
  try {
    const response = await fetcher(`${origin}${path}`, {
      headers: { "X-Acttub-Client": ACTTUB_CLIENT, "Accept-Language": "ko" },
      next: { revalidate: SERVER_REVALIDATE_SECONDS },
      signal: AbortSignal.timeout(4000),
    });
    return response.ok ? await response.json() : null;
  } catch {
    return null;
  }
}

/**
 * 운영 API(`/v2/admin/*`)를 부르는 한 곳. 인증, 시간 제한, 오류 문구를 여기서 정한다.
 * 응답 모양은 기능마다 엄격히 다시 읽으므로 여기서는 JSON 까지만 읽는다. 토큰은 브라우저로 나가지 않는다.
 */
import { acttubApiUrl, env } from './env'

/** 화면에 그대로 보여도 되는 문구만 담는다. `status` 는 운영 API 가 답한 상태(답을 못 받았으면 null)다. */
export class AdminApiError extends Error {
  constructor(message: string, readonly status: number | null = null) { super(message) }
}

/** fetch 예외에는 요청 헤더나 서명 주소가 섞일 수 있어, 우리가 적은 문구가 아니면 `fallback` 으로 바꾼다. */
export const adminErrorMessage = (error: unknown, fallback: string): string =>
  error instanceof AdminApiError ? error.message : fallback

export type AdminOptions = {
  /** 오류 문구의 주어. 예: 「댓글」 → 「댓글 요청이 15초 안에 끝나지 않았어요.」 */
  subject: string
  /** 배열은 쉼표로 잇고, 빈 배열과 undefined 는 보내지 않는다. */
  query?: Record<string, string | number | boolean | string[] | undefined>
  method?: string
  /** 파일 폼은 그대로, 나머지는 JSON 으로 보낸다. */
  body?: unknown
  timeoutMs?: number
  /** 상태 번호나 서버의 `detail` 코드에 맞춘 문구. */
  messages?: Record<string, string>
}

function failureText(status: number, detail: any, { subject, messages = {} }: AdminOptions): string {
  const known = messages[detail] ?? messages[status]
  if (known) return known
  // 새 경로가 운영에 올라가기 전에는 404, 같은 경로에 다른 메서드만 있으면 405 다.
  if (status === 404 || status === 405) return `${subject} 기능이 아직 운영 서버에 없어요.`
  if (status === 422 && Array.isArray(detail)) {
    const field = detail[0]?.loc?.at(-1)
    return `입력을 확인해 주세요${field ? ` (${field})` : ''}: ${String(detail[0]?.msg ?? '').replace(/^Value error, /, '')}`
  }
  return `${subject} 요청을 서버가 처리하지 못했어요. (HTTP ${status})`
}

export async function adminFetch(path: string, options: AdminOptions): Promise<unknown> {
  const { subject, query = {}, method = 'GET', body, timeoutMs = 15_000 } = options
  const token = env('ACTTUB_ADMIN_TOKEN')
  if (!token) throw new AdminApiError(`${subject} 요청에 쓸 서버 열쇠가 설정되지 않았어요.`)
  const url = new URL(acttubApiUrl(`/v2/admin${path}`))
  for (const [key, value = ''] of Object.entries(query)) if (String(value)) url.searchParams.set(key, String(value))
  const json = body !== undefined && !(body instanceof FormData)
  const signal = AbortSignal.timeout(timeoutMs)
  try {
    const response = await fetch(url, {
      method,
      headers: { Authorization: `Bearer ${token}`, Accept: 'application/json', ...(json && { 'Content-Type': 'application/json' }) },
      body: json ? JSON.stringify(body) : (body as FormData | undefined),
      cache: 'no-store',
      redirect: 'error',
      signal,
    })
    if (!response.ok) {
      const payload = await response.json().catch(() => null)
      throw new AdminApiError(failureText(response.status, payload?.detail, options), response.status)
    }
    return await response.json().catch((error) => { throw signal.aborted ? error : new AdminApiError(`${subject} 응답을 읽지 못했어요.`) })
  } catch (error) {
    if (error instanceof AdminApiError) throw error
    throw new AdminApiError(signal.aborted ? `${subject} 요청이 ${timeoutMs / 1000}초 안에 끝나지 않았어요.` : `${subject} 서버에 연결하지 못했어요.`)
  }
}

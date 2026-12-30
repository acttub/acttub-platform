/**
 * 운영 API(`/v2/admin/*`)를 부르는 한 곳. 인증, 시간 제한, 오류 문구를 여기서 정한다.
 * 응답 모양은 기능마다 엄격히 다시 읽으므로 여기서는 JSON 까지만 읽는다. 토큰은 브라우저로 나가지 않는다.
 */
import { acttubApiUrl, env } from './env'

const TIMEOUT_MS = 15_000

/** 화면에 그대로 보여도 되는 문구만 담는다. `status` 는 운영 API 가 답한 상태(답을 못 받았으면 null)다. */
export class AdminApiError extends Error {
  constructor(message: string, readonly status: number | null = null) { super(message) }
}

/** fetch 예외에는 요청 헤더나 서명 주소가 섞일 수 있어, 우리가 적은 문구가 아니면 `fallback` 으로 바꾼다. */
export const adminErrorMessage = (error: unknown, fallback: string): string =>
  error instanceof AdminApiError ? error.message : fallback

export type AdminOptions = {
  /** 오류 문구의 주어. 예: 「댓글」 → 「댓글 조회가 15초를 넘겼습니다.」 */
  subject: string
  /** 배열은 쉼표로 잇고, 빈 배열과 undefined 는 보내지 않는다. */
  query?: Record<string, string | number | boolean | string[] | undefined>
  method?: string
  body?: unknown
  timeoutMs?: number
  /** 상태 번호나 서버의 `detail` 코드에 맞춘 문구. */
  messages?: Record<string, string>
  request?: typeof fetch
  token?: string
}

function failure(status: number, payload: unknown, { subject, messages = {} }: AdminOptions): AdminApiError {
  const detail = (payload as { detail?: unknown } | null)?.detail
  const known = (typeof detail === 'string' ? messages[detail] : undefined) ?? messages[status]
  if (known) return new AdminApiError(known, status)
  // 새 경로가 운영에 올라가기 전에는 404, 같은 경로에 다른 메서드만 있으면 405 다.
  if (status === 404 || status === 405) return new AdminApiError(`${subject} API가 아직 운영에 배포되지 않았습니다.`, status)
  if (status === 422 && Array.isArray(detail)) {
    const first = detail[0] as { loc?: unknown[]; msg?: string } | undefined
    const field = first?.loc?.at(-1)
    return new AdminApiError(`입력을 확인해 주세요${field ? ` (${field})` : ''}: ${String(first?.msg ?? '').replace(/^Value error, /, '')}`, status)
  }
  return new AdminApiError(`${subject} 요청에 실패했습니다. (HTTP ${status})`, status)
}

export async function adminFetch(path: string, options: AdminOptions): Promise<unknown> {
  const { subject, query = {}, method = 'GET', body, timeoutMs = TIMEOUT_MS, request = fetch, token = env('ACTTUB_ADMIN_TOKEN') } = options
  if (!token) throw new AdminApiError(`${subject} 조회용 서버 인증 설정이 없습니다.`)
  const url = new URL(acttubApiUrl(`/v2/admin${path}`))
  for (const [key, value] of Object.entries(query)) {
    const text = Array.isArray(value) ? value.join(',') : String(value ?? '')
    if (text) url.searchParams.set(key, text)
  }
  const form = body instanceof FormData
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  try {
    const response = await request(url, {
      method,
      headers: {
        Authorization: `Bearer ${token}`,
        Accept: 'application/json',
        ...(body === undefined || form ? {} : { 'Content-Type': 'application/json' }),
      },
      body: form ? body : body === undefined ? undefined : JSON.stringify(body),
      cache: 'no-store',
      redirect: 'error',
      signal: controller.signal,
    })
    if (!response.ok) throw failure(response.status, await response.json().catch(() => null), options)
    try {
      return await response.json()
    } catch (error) {
      if (controller.signal.aborted) throw error
      throw new AdminApiError(`${subject} 응답을 읽지 못했습니다.`)
    }
  } catch (error) {
    if (error instanceof AdminApiError) throw error
    if (controller.signal.aborted) throw new AdminApiError(`${subject} 조회가 ${timeoutMs / 1000}초를 넘겼습니다.`)
    throw new AdminApiError(`${subject} 서버에 연결하지 못했습니다.`)
  } finally {
    clearTimeout(timer)
  }
}

/**
 * 업로드만 한 영상(/ops/uploads)의 재생 주소를 운영 API 에서 한 번에 하나씩 받는다.
 *
 * 운영 API: GET /v2/admin/upload-only-videos/{upload_intent_id}/playback (acttub-platform SOMA-570).
 * 코어가 ops-core upload_only_rows 와 같은 판정을 통과한 업로드만 600초짜리 주소로 서명한다.
 * 팀 계정·이미 연습에 쓰인 업로드·파기된 영상은 404 로 온다. 재생 주소는 화면에 저장하지 않는다.
 */
import { isLoggedIn } from './admin-auth'
import { env } from './env'
import { challengeVideoErrorMessage, challengeVideoTeamActors, validPlaybackUrl } from './challenge-videos'

export type UploadPlayback = { playback_url: string; expires_in: 600 }

const API_ROOT = 'https://acttub.com/v2/admin/upload-only-videos'
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const TIMEOUT_MS = 15_000

class UploadPlaybackError extends Error {}

export function isUploadIntentId(value: unknown): value is string {
  return typeof value === 'string' && UUID.test(value)
}

function parsePlayback(value: unknown): UploadPlayback | null {
  if (!value || typeof value !== 'object') return null
  const payload = value as Record<string, unknown>
  if (!validPlaybackUrl(payload.playback_url) || payload.expires_in !== 600) return null
  return { playback_url: payload.playback_url, expires_in: 600 }
}

export async function readUploadPlayback(
  id: string,
  request: typeof fetch = fetch,
  token = env('ACTTUB_ADMIN_TOKEN'),
  timeoutMs = TIMEOUT_MS,
  teamActors: () => string[] = challengeVideoTeamActors,
): Promise<UploadPlayback> {
  if (!isUploadIntentId(id)) throw new UploadPlaybackError('올바르지 않은 업로드 식별자입니다.')
  if (!token) throw new UploadPlaybackError('영상 조회용 서버 인증 설정이 없습니다.')
  const url = new URL(`${API_ROOT}/${id.toLowerCase()}/playback`)
  const actors = teamActors()
  if (actors.length) url.searchParams.set('exclude_actors', actors.join(','))

  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  let payload: unknown
  try {
    const response = await request(url, {
      method: 'GET',
      headers: { Authorization: `Bearer ${token}`, Accept: 'application/json' },
      cache: 'no-store',
      redirect: 'error',
      signal: controller.signal,
    })
    if (!response.ok) {
      throw new UploadPlaybackError(response.status === 404
        ? '재생할 수 없는 영상입니다. 배우가 보관함에서 지웠거나, 그새 연습·챌린지에 쓰였거나, 파기됐거나, 팀 계정입니다.'
        : `영상 재생 주소 조회에 실패했습니다. (HTTP ${response.status})`)
    }
    try {
      payload = await response.json()
    } catch {
      throw new UploadPlaybackError('영상 재생 주소 응답을 읽지 못했습니다.')
    }
  } catch (error) {
    if (error instanceof UploadPlaybackError) throw error
    if (controller.signal.aborted) throw new UploadPlaybackError('영상 재생 주소 조회가 15초를 넘겼습니다.')
    // fetch 예외에는 요청 헤더나 서명 URL이 섞일 수 있으므로 외부 문구를 그대로 내보내지 않는다.
    throw new UploadPlaybackError('영상 재생 주소 서버에 연결하지 못했습니다.')
  } finally {
    clearTimeout(timer)
  }
  const result = parsePlayback(payload)
  if (!result) throw new UploadPlaybackError('영상 재생 주소 응답 형식이 올바르지 않습니다.')
  return result
}

export type SignedUpload = { url: string } | { error: string }

/**
 * 화면에 보일 업로드들의 재생 주소를 한 번에 받는다(동시에 concurrency 개씩).
 * 하나가 실패해도 나머지는 그대로 보인다 — 실패한 칸에는 이유만 적는다.
 */
export async function signUploads(
  ids: string[],
  read: (id: string) => Promise<UploadPlayback> = (id) => readUploadPlayback(id),
  concurrency = 8,
): Promise<Map<string, SignedUpload>> {
  const unique = [...new Set(ids)]
  const out = new Map<string, SignedUpload>()
  let next = 0
  const worker = async () => {
    while (next < unique.length) {
      const id = unique[next++]
      try {
        out.set(id, { url: (await read(id)).playback_url })
      } catch (error) {
        out.set(id, { error: uploadPlaybackErrorMessage(error) })
      }
    }
  }
  await Promise.all(Array.from({ length: Math.max(1, Math.min(concurrency, unique.length)) }, worker))
  return out
}

export function uploadPlaybackErrorMessage(error: unknown): string {
  if (error instanceof UploadPlaybackError) return error.message
  // 팀 제외 목록 오류는 챌린지 쪽 문구를 그대로 쓴다(같은 목록이다).
  const shared = challengeVideoErrorMessage(error)
  return shared === '챌린지 영상 요청을 처리하지 못했습니다.' ? '영상 요청을 처리하지 못했습니다.' : shared
}

const headers = {
  'Cache-Control': 'private, no-store',
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'X-Robots-Tag': 'noindex, nofollow',
}

type Dependencies = {
  authenticate?: (request: Request) => Promise<boolean>
  readPlayback?: (id: string) => Promise<UploadPlayback>
}

/** 인증을 통과한 요청만 운영 API 호출 단계로 넘긴다. */
export function createUploadPlaybackHandler(dependencies: Dependencies = {}) {
  const authenticate = dependencies.authenticate ?? isLoggedIn
  const readPlayback = dependencies.readPlayback ?? ((id: string) => readUploadPlayback(id))

  return async (request: Request, url = new URL(request.url)): Promise<Response> => {
    if (!(await authenticate(request))) {
      return Response.json({ error: '로그인이 필요합니다.' }, { status: 401, headers })
    }
    const id = url.searchParams.get('id')
    if (!isUploadIntentId(id)) {
      return Response.json({ error: '올바르지 않은 영상 요청입니다.' }, { status: 400, headers })
    }
    try {
      return Response.json(await readPlayback(id), { headers })
    } catch (error) {
      return Response.json({ error: uploadPlaybackErrorMessage(error) }, { status: 502, headers })
    }
  }
}

import { acttubApiUrl, env } from './env'
import { teamActorsJson } from './private-data'

export type ChallengeVideoVisibility = 'all' | 'public' | 'private'
export type ChallengeVideoFilters = { visibility: ChallengeVideoVisibility; limit: 50 | 100 }
export type ChallengeVideoEntry = {
  id: string
  actor: string
  created_at: string
  visibility: Exclude<ChallengeVideoVisibility, 'all'>
  status: string
  challenge_kind: string
  challenge_ref: string
  has_video: boolean
  /** 받은 좋아요(팀 계정 포함). 서버가 아직 안 주면 null. */
  likes: number | null
  /** 그중 팀 밖 배우가 누른 좋아요. 서버가 아직 안 주면 null. */
  outside_likes: number | null
}
export type ChallengeVideoList = { entries: ChallengeVideoEntry[]; count: number }
export type ChallengeVideoPlayback = { playback_url: string; expires_in: 600 }

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const ALIAS = /^[0-9a-f]{8}$/
const PREFIXED_ALIAS = /^배우 ([0-9a-f]{8})$/
const SAFE_LABEL = /^[^\u0000-\u001f\u007f<>]{1,64}$/
const TIMEOUT_MS = 15_000

class ChallengeVideoRequestError extends Error {}

export function challengeVideoFilters(params: URLSearchParams): ChallengeVideoFilters {
  const visibility = params.get('visibility')
  return {
    visibility: visibility === 'public' || visibility === 'private' ? visibility : 'all',
    limit: params.get('limit') === '100' ? 100 : 50,
  }
}

/** 코어가 `8hex` 또는 기존 UI형 `배우 8hex`를 보내도 화면에서는 한 형식으로 보인다. */
export function normalizeChallengeActor(value: unknown): string | null {
  if (typeof value !== 'string') return null
  const normalized = value.toLowerCase()
  if (ALIAS.test(normalized)) return normalized
  return normalized.match(PREFIXED_ALIAS)?.[1] ?? null
}

export function isChallengeVideoId(value: unknown): value is string {
  return typeof value === 'string' && UUID.test(value)
}

export function challengeVideoTeamActors(source: unknown = teamActorsJson()): string[] {
  const actors = (source as any)?.actors
  if (!Array.isArray(actors)) throw new ChallengeVideoRequestError('팀 제외 목록 형식이 올바르지 않습니다.')
  const values = actors.map((item: any) => normalizeChallengeActor(item?.actor))
  if (values.some((value: string | null) => value === null)) {
    throw new ChallengeVideoRequestError('팀 제외 목록에 올바르지 않은 배우 가명이 있습니다.')
  }
  return [...new Set(values as string[])]
}

function validCreatedAt(value: unknown): value is string {
  return typeof value === 'string' && value.length <= 64 && Number.isFinite(Date.parse(value))
}

function validLabel(value: unknown): value is string {
  return typeof value === 'string' && SAFE_LABEL.test(value)
}

const likeCount = (value: unknown): value is number => Number.isInteger(value) && Number(value) >= 0
const optionalLikeCount = (value: unknown) => value === undefined || value === null || likeCount(value)

function parseEntry(value: unknown): ChallengeVideoEntry | null {
  if (!value || typeof value !== 'object') return null
  const item = value as Record<string, unknown>
  const actor = normalizeChallengeActor(item.actor)
  const id = typeof item.id === 'string' ? item.id.toLowerCase() : ''
  const challengeRef = typeof item.challenge_ref === 'string' ? item.challenge_ref.toLowerCase() : ''
  if (!isChallengeVideoId(id) || !actor || !validCreatedAt(item.created_at)
    || (item.visibility !== 'public' && item.visibility !== 'private')
    || !validLabel(item.status) || !validLabel(item.challenge_kind)
    || !ALIAS.test(challengeRef) || typeof item.has_video !== 'boolean'
    || !optionalLikeCount(item.likes) || !optionalLikeCount(item.outside_likes)) return null
  return {
    id,
    actor,
    created_at: item.created_at,
    visibility: item.visibility,
    status: item.status,
    challenge_kind: item.challenge_kind,
    challenge_ref: challengeRef,
    has_video: item.has_video,
    likes: likeCount(item.likes) ? item.likes : null,
    outside_likes: likeCount(item.outside_likes) ? item.outside_likes : null,
  }
}

function parseList(value: unknown): ChallengeVideoList | null {
  if (!value || typeof value !== 'object') return null
  const payload = value as Record<string, unknown>
  if (!Array.isArray(payload.entries) || !Number.isInteger(payload.count) || Number(payload.count) < payload.entries.length) return null
  const entries = payload.entries.map(parseEntry)
  if (entries.some(item => item === null)) return null
  const ids = entries.map(item => item!.id)
  if (new Set(ids).size !== ids.length) return null
  return { entries: entries as ChallengeVideoEntry[], count: Number(payload.count) }
}

export function validPlaybackUrl(value: unknown): value is string {
  if (typeof value !== 'string' || value.length > 8192) return false
  try {
    const url = new URL(value)
    return url.protocol === 'https:' && Boolean(url.hostname) && !url.username && !url.password
  } catch {
    return false
  }
}

function parsePlayback(value: unknown): ChallengeVideoPlayback | null {
  if (!value || typeof value !== 'object') return null
  const payload = value as Record<string, unknown>
  if (!validPlaybackUrl(payload.playback_url) || payload.expires_in !== 600) return null
  return { playback_url: payload.playback_url, expires_in: 600 }
}

async function requestAdminJson(
  url: URL,
  kind: '목록' | '재생 주소',
  request: typeof fetch,
  token: string,
  timeoutMs = TIMEOUT_MS,
): Promise<unknown> {
  if (!token) throw new ChallengeVideoRequestError('챌린지 영상 조회용 서버 인증 설정이 없습니다.')
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  try {
    const response = await request(url, {
      method: 'GET',
      headers: { Authorization: `Bearer ${token}`, Accept: 'application/json' },
      cache: 'no-store',
      redirect: 'error',
      signal: controller.signal,
    })
    if (!response.ok) {
      throw new ChallengeVideoRequestError(response.status === 404
        ? (kind === '목록' ? '챌린지 영상 목록 API가 아직 운영에 배포되지 않았습니다.' : '영상을 찾을 수 없거나 조회 대상에서 제외된 참여작입니다.')
        : `챌린지 영상 ${kind} 조회에 실패했습니다. (HTTP ${response.status})`)
    }
    try {
      return await response.json()
    } catch {
      throw new ChallengeVideoRequestError(`챌린지 영상 ${kind} 응답을 읽지 못했습니다.`)
    }
  } catch (error) {
    if (error instanceof ChallengeVideoRequestError) throw error
    if (controller.signal.aborted) throw new ChallengeVideoRequestError(`챌린지 영상 ${kind} 조회가 15초를 넘겼습니다.`)
    // fetch 예외에는 요청 헤더나 서명 URL이 섞일 수 있으므로 외부 문구를 그대로 내보내지 않는다.
    throw new ChallengeVideoRequestError(`챌린지 영상 ${kind} 서버에 연결하지 못했습니다.`)
  } finally {
    clearTimeout(timer)
  }
}

export async function readChallengeVideos(
  filters: ChallengeVideoFilters,
  request: typeof fetch = fetch,
  token = env('ACTTUB_ADMIN_TOKEN'),
  timeoutMs = TIMEOUT_MS,
): Promise<ChallengeVideoList> {
  const url = new URL(acttubApiUrl('/v2/admin/challenge-videos'))
  url.searchParams.set('limit', String(filters.limit))
  url.searchParams.set('visibility', filters.visibility)
  const actors = challengeVideoTeamActors()
  if (actors.length) url.searchParams.set('exclude_actors', actors.join(','))
  const result = parseList(await requestAdminJson(url, '목록', request, token, timeoutMs))
  if (!result) throw new ChallengeVideoRequestError('챌린지 영상 목록 응답 형식이 올바르지 않습니다. 빈 목록으로 처리하지 않았습니다.')
  return result
}

export async function readChallengeVideoPlayback(
  id: string,
  request: typeof fetch = fetch,
  token = env('ACTTUB_ADMIN_TOKEN'),
  timeoutMs = TIMEOUT_MS,
): Promise<ChallengeVideoPlayback> {
  if (!isChallengeVideoId(id)) throw new ChallengeVideoRequestError('올바르지 않은 챌린지 영상 식별자입니다.')
  const url = new URL(acttubApiUrl(`/v2/admin/challenge-videos/${id.toLowerCase()}/playback`))
  const actors = challengeVideoTeamActors()
  if (actors.length) url.searchParams.set('exclude_actors', actors.join(','))
  const result = parsePlayback(await requestAdminJson(url, '재생 주소', request, token, timeoutMs))
  if (!result) throw new ChallengeVideoRequestError('챌린지 영상 재생 주소 응답 형식이 올바르지 않습니다.')
  return result
}

export function challengeVideoErrorMessage(error: unknown): string {
  return error instanceof ChallengeVideoRequestError ? error.message : '챌린지 영상 요청을 처리하지 못했습니다.'
}

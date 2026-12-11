/**
 * 지금 어떤 챌린지들이 있는지 — 운영 API `GET /v2/admin/challenges` 를 live 로 읽는다.
 * 챌린지는 앱에 공개되는 글이라 대사·작품을 보여 주지만, 저장본(ops-data)에는 남기지 않는다.
 * 팀 계정이 연 챌린지도 빼지 않고 "팀 계정"으로 표시한다.
 */
import { env } from './env'
import { challengeVideoTeamActors } from './challenge-videos'

export type ChallengeState = 'active' | 'scheduled' | 'ended'
export type ChallengeListRow = {
  id: string
  line: string
  work: string
  character: string | null
  origin: 'team' | 'member'
  host_actor: string | null
  host_is_team: boolean
  duration_days: number
  featured_on: string | null
  starts_at: string
  ends_at: string
  state: ChallengeState
  moderation: string
  entries: number
  public_entries: number
  outside_entries: number
  /** 삭제되지 않은 참여작이 받은 좋아요(팀 계정 포함). 서버가 아직 안 주면 null. */
  likes: number | null
  /** 그중 팀 밖 배우가 누른 좋아요. 서버가 아직 안 주면 null. */
  outside_likes: number | null
}
export type ChallengeList = { challenges: ChallengeListRow[]; count: number }

const API_URL = 'https://acttub.com/v2/admin/challenges'
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const ALIAS = /^[0-9a-f]{8}$/
const DAY = /^\d{4}-\d{2}-\d{2}$/
const TIMEOUT_MS = 15_000

class ChallengeListError extends Error {}

const count = (value: unknown): value is number => Number.isInteger(value) && Number(value) >= 0
const text = (value: unknown, max: number): value is string => typeof value === 'string' && value.length >= 1 && value.length <= max
const optionalCount = (value: unknown) => value === undefined || value === null || count(value)
const time = (value: unknown): value is string => typeof value === 'string' && value.length <= 64 && Number.isFinite(Date.parse(value))

function parseRow(value: unknown): ChallengeListRow | null {
  if (!value || typeof value !== 'object') return null
  const row = value as Record<string, unknown>
  const id = typeof row.id === 'string' ? row.id.toLowerCase() : ''
  const host = typeof row.host_actor === 'string' ? row.host_actor.toLowerCase() : null
  if (!UUID.test(id) || !text(row.line, 400) || !text(row.work, 200)
    || !(row.character === null || row.character === undefined || text(row.character, 200))
    || (row.origin !== 'team' && row.origin !== 'member')
    || !(host === null || ALIAS.test(host)) || typeof row.host_is_team !== 'boolean'
    || !count(row.duration_days)
    || !(row.featured_on === null || row.featured_on === undefined || (typeof row.featured_on === 'string' && DAY.test(row.featured_on)))
    || !time(row.starts_at) || !time(row.ends_at)
    || (row.state !== 'active' && row.state !== 'scheduled' && row.state !== 'ended')
    || !text(row.moderation, 32)
    || !count(row.entries) || !count(row.public_entries) || !count(row.outside_entries)
    || !optionalCount(row.likes) || !optionalCount(row.outside_likes)) return null
  return {
    id,
    line: row.line,
    work: row.work,
    character: typeof row.character === 'string' ? row.character : null,
    origin: row.origin,
    host_actor: host,
    host_is_team: row.host_is_team,
    duration_days: row.duration_days,
    featured_on: typeof row.featured_on === 'string' ? row.featured_on : null,
    starts_at: row.starts_at,
    ends_at: row.ends_at,
    state: row.state,
    moderation: row.moderation,
    entries: row.entries,
    public_entries: row.public_entries,
    outside_entries: row.outside_entries,
    likes: count(row.likes) ? row.likes : null,
    outside_likes: count(row.outside_likes) ? row.outside_likes : null,
  }
}

export function parseChallengeList(value: unknown): ChallengeList | null {
  if (!value || typeof value !== 'object') return null
  const payload = value as Record<string, unknown>
  if (!Array.isArray(payload.challenges) || !count(payload.count) || Number(payload.count) < payload.challenges.length) return null
  const rows = payload.challenges.map(parseRow)
  if (rows.some((row) => row === null)) return null
  return { challenges: rows as ChallengeListRow[], count: Number(payload.count) }
}

export async function readChallengeList(
  request: typeof fetch = fetch,
  token = env('ACTTUB_ADMIN_TOKEN'),
  timeoutMs = TIMEOUT_MS,
): Promise<ChallengeList> {
  if (!token) throw new ChallengeListError('챌린지 목록 조회용 서버 인증 설정이 없습니다.')
  const url = new URL(API_URL)
  url.searchParams.set('limit', '100')
  const actors = challengeVideoTeamActors()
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
    // 이 API 가 운영에 배포되기 전에는 같은 경로에 GET 이 없어 405 가 난다.
    if (response.status === 404 || response.status === 405) {
      throw new ChallengeListError('챌린지 목록 API가 아직 운영에 배포되지 않았습니다.')
    }
    if (!response.ok) throw new ChallengeListError(`챌린지 목록 조회에 실패했습니다. (HTTP ${response.status})`)
    try {
      payload = await response.json()
    } catch {
      throw new ChallengeListError('챌린지 목록 응답을 읽지 못했습니다.')
    }
  } catch (error) {
    if (error instanceof ChallengeListError) throw error
    if (controller.signal.aborted) throw new ChallengeListError('챌린지 목록 조회가 15초를 넘겼습니다.')
    throw new ChallengeListError('챌린지 목록 서버에 연결하지 못했습니다.')
  } finally {
    clearTimeout(timer)
  }
  const result = parseChallengeList(payload)
  if (!result) throw new ChallengeListError('챌린지 목록 응답 형식이 올바르지 않습니다. 빈 목록으로 처리하지 않았습니다.')
  return result
}

export function challengeListErrorMessage(error: unknown): string {
  return error instanceof ChallengeListError ? error.message : '챌린지 목록을 불러오지 못했습니다.'
}

export const challengeStateLabel: Record<ChallengeState, string> = { active: '진행 중', scheduled: '예정', ended: '종료' }

export function challengeHostLabel(row: Pick<ChallengeListRow, 'origin' | 'host_actor' | 'host_is_team'>): string {
  if (row.origin === 'team') return 'Acttub 공식(관리자)'
  if (row.host_is_team) return `팀 계정 · 배우 ${row.host_actor ?? '—'}`
  return row.host_actor ? `배우 ${row.host_actor}` : '주최자 탈퇴'
}

export function challengeModerationLabel(value: string): string {
  return value === 'visible' ? '노출' : value === 'review' ? '검토 중' : value === 'hidden' ? '숨김' : value
}

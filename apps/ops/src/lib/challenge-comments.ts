/**
 * 챌린지 참여작 댓글 — 운영 API `GET /v2/admin/challenge-comments` 를 live 로 읽는다.
 * 댓글은 앱에서 다른 배우에게 보이는 글이라 본문을 보여 주지만, 저장본(ops-data)에는 남기지 않는다.
 * 팀이 쓴 댓글·팀 참여작의 댓글도 빼지 않고 "팀"으로 표시한다.
 */
import { env } from './env'
import { challengeVideoTeamActors } from './challenge-videos'

export type ChallengeCommentRow = {
  id: string
  entry_id: string
  entry_actor: string
  entry_is_team: boolean
  entry_visibility: 'public' | 'private'
  challenge_ref: string
  actor: string
  actor_is_team: boolean
  body: string
  status: 'visible' | 'hidden'
  created_at: string
}
export type ChallengeCommentList = { comments: ChallengeCommentRow[]; count: number }

const API_URL = 'https://acttub.com/v2/admin/challenge-comments'
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const ALIAS = /^[0-9a-f]{8}$/
const TIMEOUT_MS = 15_000
export const CHALLENGE_COMMENT_LIMIT = 200

class ChallengeCommentError extends Error {}

const count = (value: unknown): value is number => Number.isInteger(value) && Number(value) >= 0
const alias = (value: unknown): value is string => typeof value === 'string' && ALIAS.test(value)
const time = (value: unknown): value is string => typeof value === 'string' && value.length <= 64 && Number.isFinite(Date.parse(value))

function parseRow(value: unknown): ChallengeCommentRow | null {
  if (!value || typeof value !== 'object') return null
  const row = value as Record<string, unknown>
  const id = typeof row.id === 'string' ? row.id.toLowerCase() : ''
  const entryId = typeof row.entry_id === 'string' ? row.entry_id.toLowerCase() : ''
  if (!UUID.test(id) || !UUID.test(entryId)
    || !alias(row.entry_actor) || typeof row.entry_is_team !== 'boolean'
    || (row.entry_visibility !== 'public' && row.entry_visibility !== 'private')
    || !alias(row.challenge_ref) || !alias(row.actor) || typeof row.actor_is_team !== 'boolean'
    || typeof row.body !== 'string' || row.body.length < 1 || row.body.length > 500
    || (row.status !== 'visible' && row.status !== 'hidden')
    || !time(row.created_at)) return null
  return {
    id,
    entry_id: entryId,
    entry_actor: row.entry_actor,
    entry_is_team: row.entry_is_team,
    entry_visibility: row.entry_visibility,
    challenge_ref: row.challenge_ref,
    actor: row.actor,
    actor_is_team: row.actor_is_team,
    body: row.body,
    status: row.status,
    created_at: row.created_at,
  }
}

export function parseChallengeComments(value: unknown): ChallengeCommentList | null {
  if (!value || typeof value !== 'object') return null
  const payload = value as Record<string, unknown>
  if (!Array.isArray(payload.comments) || !count(payload.count) || Number(payload.count) < payload.comments.length) return null
  const rows = payload.comments.map(parseRow)
  if (rows.some((row) => row === null)) return null
  return { comments: rows as ChallengeCommentRow[], count: Number(payload.count) }
}

export async function readChallengeComments(
  request: typeof fetch = fetch,
  token = env('ACTTUB_ADMIN_TOKEN'),
  timeoutMs = TIMEOUT_MS,
): Promise<ChallengeCommentList> {
  if (!token) throw new ChallengeCommentError('댓글 조회용 서버 인증 설정이 없습니다.')
  const url = new URL(API_URL)
  url.searchParams.set('limit', String(CHALLENGE_COMMENT_LIMIT))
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
    if (response.status === 404 || response.status === 405) {
      throw new ChallengeCommentError('댓글 API가 아직 운영에 배포되지 않았습니다.')
    }
    if (!response.ok) throw new ChallengeCommentError(`댓글 조회에 실패했습니다. (HTTP ${response.status})`)
    try {
      payload = await response.json()
    } catch {
      throw new ChallengeCommentError('댓글 응답을 읽지 못했습니다.')
    }
  } catch (error) {
    if (error instanceof ChallengeCommentError) throw error
    if (controller.signal.aborted) throw new ChallengeCommentError('댓글 조회가 15초를 넘겼습니다.')
    throw new ChallengeCommentError('댓글 서버에 연결하지 못했습니다.')
  } finally {
    clearTimeout(timer)
  }
  const result = parseChallengeComments(payload)
  if (!result) throw new ChallengeCommentError('댓글 응답 형식이 올바르지 않습니다. 빈 목록으로 처리하지 않았습니다.')
  return result
}

export function challengeCommentErrorMessage(error: unknown): string {
  return error instanceof ChallengeCommentError ? error.message : '댓글을 불러오지 못했습니다.'
}

/** 참여작 id → 그 참여작의 댓글(오래된 것부터). 앱 댓글 시트처럼 위에서 아래로 읽게 한다. */
export function commentsByEntry(rows: ChallengeCommentRow[]): Map<string, ChallengeCommentRow[]> {
  const grouped = new Map<string, ChallengeCommentRow[]>()
  for (const row of rows) {
    const list = grouped.get(row.entry_id) ?? []
    list.push(row)
    grouped.set(row.entry_id, list)
  }
  for (const list of grouped.values()) list.sort((a, b) => Date.parse(a.created_at) - Date.parse(b.created_at))
  return grouped
}

export function commentAuthorLabel(row: Pick<ChallengeCommentRow, 'actor' | 'actor_is_team'>): string {
  return row.actor_is_team ? `팀 · 배우 ${row.actor}` : `배우 ${row.actor}`
}

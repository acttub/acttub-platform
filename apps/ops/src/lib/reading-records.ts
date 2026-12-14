import { env } from './env'
import { challengeVideoTeamActors, normalizeChallengeActor, validPlaybackUrl } from './challenge-videos'

export type ReadingStatus = 'in_progress' | 'completed' | 'stopped'
export type ReadingFilters = { status: ReadingStatus | 'all'; limit: 50 | 100 }
export type ReadingSession = {
  id: string; actor: string; script_title: string; started_at: string; ended_at: string | null
  status: ReadingStatus; mode: 'read' | 'quiz'; elapsed_seconds: number; recording_count: number
}
export type ReadingLine = { id: string; ordinal: number; kind: 'dialogue' | 'direction' | 'scene'; character_name: string | null; text: string; in_range: boolean; is_mine: boolean }
export type ReadingRecording = { id: string; line_id: string; attempt_no: number; duration_ms: number; created_at: string; transcript_source: 'stt' | 'none'; transcript: string | null; matched: boolean | null }
export type ReadingList = { sessions: ReadingSession[]; count: number }
export type ReadingDetail = { session: ReadingSession; lines: ReadingLine[]; recordings: ReadingRecording[] }
export type ReadingPlayback = { playback_url: string; expires_in: 600 }
const ROOT = 'https://acttub.com/v2/admin'
const statuses = ['in_progress', 'completed', 'stopped']
/** 목록 필터로 고를 수 있는 상태. 서버(V31)가 중단(stopped)을 없애 그 필터는 422 라 고르지 않는다. 옛 회차의 stopped 는 읽기만 한다. */
export const READING_FILTER_STATUSES = ['in_progress', 'completed'] as const
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export const isReadingId = (value: unknown): value is string => typeof value === 'string' && uuid.test(value)
const object = (v: unknown): v is Record<string, any> => Boolean(v) && typeof v === 'object' && !Array.isArray(v)
const date = (v: unknown): v is string => typeof v === 'string' && v.length <= 64 && Number.isFinite(Date.parse(v))
const integer = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) >= 0
const text = (v: unknown, max = 100000): v is string => typeof v === 'string' && v.length <= max
const nullableText = (v: unknown) => v === null || text(v)
const unique = (rows: { id: string }[]) => new Set(rows.map(row => row.id)).size === rows.length
class ReadingRequestError extends Error {}

export function readingFilters(params: URLSearchParams): ReadingFilters {
  const status = params.get('status')
  return { status: (READING_FILTER_STATUSES as readonly string[]).includes(status ?? '') ? status as ReadingStatus : 'all', limit: params.get('limit') === '100' ? 100 : 50 }
}
function session(v: unknown): ReadingSession | null {
  if (!object(v)) return null
  const actor = normalizeChallengeActor(v.actor)
  if (!isReadingId(v.id) || !actor || !text(v.script_title, 200) || !date(v.started_at)
    || !(v.ended_at === null || date(v.ended_at)) || !statuses.includes(v.status)
    || !['read', 'quiz'].includes(v.mode) || !integer(v.elapsed_seconds) || !integer(v.recording_count)) return null
  return { id: v.id, actor, script_title: v.script_title, started_at: v.started_at, ended_at: v.ended_at,
    status: v.status, mode: v.mode, elapsed_seconds: v.elapsed_seconds, recording_count: v.recording_count }
}
function parseList(v: unknown): ReadingList | null {
  if (!object(v) || !Array.isArray(v.sessions) || v.sessions.length > 100 || !integer(v.count) || v.count !== v.sessions.length) return null
  const rows = v.sessions.map(session)
  if (rows.some(row => !row) || !unique(rows as ReadingSession[])) return null
  return { sessions: rows as ReadingSession[], count: v.count }
}
function line(v: unknown): ReadingLine | null {
  if (!object(v) || !isReadingId(v.id) || !integer(v.ordinal) || v.ordinal < 1
    || !['dialogue', 'direction', 'scene'].includes(v.kind) || !nullableText(v.character_name) || !text(v.text)
    || typeof v.in_range !== 'boolean' || typeof v.is_mine !== 'boolean') return null
  return { id: v.id, ordinal: v.ordinal, kind: v.kind, character_name: v.character_name,
    text: v.text, in_range: v.in_range, is_mine: v.is_mine }
}
function recording(v: unknown): ReadingRecording | null {
  if (!object(v) || !isReadingId(v.id) || !isReadingId(v.line_id) || !integer(v.attempt_no) || v.attempt_no < 1
    || !integer(v.duration_ms) || !date(v.created_at) || !['stt', 'none'].includes(v.transcript_source)
    || !nullableText(v.transcript) || !(v.matched === null || typeof v.matched === 'boolean')) return null
  return { id: v.id, line_id: v.line_id, attempt_no: v.attempt_no, duration_ms: v.duration_ms,
    created_at: v.created_at, transcript_source: v.transcript_source, transcript: v.transcript, matched: v.matched }
}
function parseDetail(v: unknown): ReadingDetail | null {
  if (!object(v) || !Array.isArray(v.lines) || v.lines.length > 3000 || !Array.isArray(v.recordings) || v.recordings.length > 3000) return null
  const card = session(v.session), lines = v.lines.map(line), recordings = v.recordings.map(recording)
  if (!card || lines.some(row => !row) || recordings.some(row => !row)
    || !unique(lines as ReadingLine[]) || !unique(recordings as ReadingRecording[])) return null
  const ids = new Set(lines.map(row => row!.id))
  if (recordings.some(row => !ids.has(row!.line_id))) return null
  return { session: card, lines: lines as ReadingLine[], recordings: recordings as ReadingRecording[] }
}
function parsePlayback(v: unknown): ReadingPlayback | null {
  return object(v) && v.expires_in === 600 && validPlaybackUrl(v.playback_url)
    ? { playback_url: v.playback_url, expires_in: 600 } : null
}
async function requestJson(endpoint: string, params: Record<string, string>, request: typeof fetch, token: string, timeoutMs: number) {
  if (!token) throw new ReadingRequestError('리딩 조회용 서버 인증 설정이 없습니다.')
  const url = new URL(ROOT + endpoint)
  for (const [key, value] of Object.entries(params)) url.searchParams.set(key, value)
  let excluded: string[]
  try { excluded = challengeVideoTeamActors() } catch { throw new ReadingRequestError('팀 제외 목록을 확인하지 못했습니다.') }
  if (excluded.length) url.searchParams.set('exclude_actors', excluded.join(','))
  const controller = new AbortController(), timer = setTimeout(() => controller.abort(), timeoutMs)
  try {
    const response = await request(url, { method: 'GET', headers: { Authorization: `Bearer ${token}`, Accept: 'application/json' }, cache: 'no-store', redirect: 'error', signal: controller.signal })
    if (!response.ok) throw new ReadingRequestError(response.status === 404
      ? '리딩 자료를 찾을 수 없거나 조회 대상에서 제외되었습니다.' : `리딩 조회에 실패했습니다. (HTTP ${response.status})`)
    try { return await response.json() } catch { throw new ReadingRequestError('리딩 응답을 읽지 못했습니다.') }
  } catch (error) {
    if (error instanceof ReadingRequestError) throw error
    throw new ReadingRequestError(controller.signal.aborted ? '리딩 조회가 제한 시간을 넘겼습니다.' : '리딩 서버에 연결하지 못했습니다.')
  } finally { clearTimeout(timer) }
}
export async function readReadingSessions(filters: ReadingFilters, request: typeof fetch = fetch, token = env('ACTTUB_ADMIN_TOKEN'), timeoutMs = 15000): Promise<ReadingList> {
  const result = parseList(await requestJson('/reading-sessions', { status: filters.status, limit: String(filters.limit) }, request, token, timeoutMs))
  if (!result) throw new ReadingRequestError('리딩 목록 응답 형식이 올바르지 않습니다.')
  return result
}
export async function readReadingDetail(id: string, request: typeof fetch = fetch, token = env('ACTTUB_ADMIN_TOKEN'), timeoutMs = 15000): Promise<ReadingDetail> {
  if (!isReadingId(id)) throw new ReadingRequestError('올바르지 않은 리딩 회차입니다.')
  const result = parseDetail(await requestJson(`/reading-sessions/${id}`, {}, request, token, timeoutMs))
  if (!result || result.session.id.toLowerCase() !== id.toLowerCase()) throw new ReadingRequestError('리딩 상세 응답 형식이 올바르지 않습니다.')
  return result
}
export async function readReadingPlayback(id: string, request: typeof fetch = fetch, token = env('ACTTUB_ADMIN_TOKEN'), timeoutMs = 15000): Promise<ReadingPlayback> {
  if (!isReadingId(id)) throw new ReadingRequestError('올바르지 않은 녹음 식별자입니다.')
  const result = parsePlayback(await requestJson(`/reading-recordings/${id}/playback`, {}, request, token, timeoutMs))
  if (!result) throw new ReadingRequestError('리딩 재생 주소 응답 형식이 올바르지 않습니다.')
  return result
}
export function readingErrorMessage(error: unknown): string {
  return error instanceof ReadingRequestError ? error.message : '리딩 요청을 처리하지 못했습니다.'
}

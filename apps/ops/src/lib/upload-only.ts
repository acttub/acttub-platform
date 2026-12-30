/**
 * 영상 업로드는 끝났지만 아직 어떤 연습·챌린지에도 쓰이지 않은 업로드. 원본은 운영 API ops-core 의 `upload_only_rows` 다.
 * 업로드 목적(코칭용·보관용)과 이미 끊긴 연결은 알 수 없으므로, 이 숫자는 이탈이나 실패가 아니라 「아직 안 이어진 것」이다.
 * 앱은 영상을 고르는 즉시 올리고 웹은 「질문 받기」를 눌러야 올리므로 대부분 앱 업로드가 잡힌다.
 */
import { kstDate } from './days'
import { pick } from './format'

/** 연습 세션 행(ops-core `sessions[]`)에서도 쓰는 칸. */
export type PracticeRow = { created_at: string; actor: string; is_team: boolean; platform: string }
export type UploadRow = PracticeRow & { upload_intent_id: string; device: string | null; duration_ms: number | null }

export const DAYS = { '7': '최근 7일', '14': '최근 14일', '30': '최근 30일' }
export const PLATFORMS = { '': '전체', 앱: '앱', 웹: '웹' }
/** 이보다 짧으면 잘못 눌렀거나 시험한 것일 수 있다. */
export const SHORT_UPLOAD_MS = 3_000
const isShort = (row: UploadRow) => row.duration_ms !== null && row.duration_ms < SHORT_UPLOAD_MS

export const uploadFilters = (params: URLSearchParams) => ({
  days: pick(params, 'days', DAYS, '14'), platform: pick(params, 'platform', PLATFORMS, ''), includeTeam: params.has('team'),
})

export function formatDuration(ms: number | null): string {
  if (ms === null) return '—'
  if (ms < 60_000) return `${(ms / 1000).toFixed(1)}초`
  const seconds = Math.round(ms / 1000)
  return `${Math.floor(seconds / 60)}분 ${seconds % 60}초`
}

/** 배우 수. 가명은 「배우 1234abcd」로 온다. */
const actors = (rows: PracticeRow[]) => new Set(rows.map((row) => row.actor)).size

export function buildUploadView({ uploads, practices, filters, teamActors, now }: {
  uploads: UploadRow[]; practices: PracticeRow[]; filters: ReturnType<typeof uploadFilters>; teamActors: string[]; now: number
}) {
  const team = new Set(teamActors.map((actor) => `배우 ${actor}`))
  const keep = (row: PracticeRow) =>
    (filters.includeTeam || !(row.is_team || team.has(row.actor))) && (!filters.platform || row.platform === filters.platform)
  // 오늘부터 거슬러 한국 날짜로 센다.
  const dates = Array.from({ length: Number(filters.days) }, (_, index) => kstDate(now - index * 86_400_000)!)
  const practiced = practices.filter(keep)
  const byActor = Map.groupBy(practiced, (row) => row.actor)
  const rows = uploads.filter((row) => keep(row) && dates.includes(kstDate(row.created_at) ?? '')).map((row) => {
    const own = byActor.get(row.actor) ?? []
    return { ...row, practiceCount: own.length, practicedLater: own.some((it) => Date.parse(it.created_at) >= Date.parse(row.created_at)) }
  }).sort((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at) || b.upload_intent_id.localeCompare(a.upload_intent_id))
  const daily = dates.map((date) => {
    const list = rows.filter((row) => kstDate(row.created_at) === date)
    const done = practiced.filter((row) => kstDate(row.created_at) === date).length
    return { date, uploadOnly: list.length, uploadOnlyActors: actors(list), practices: done, shortUploads: list.filter(isShort).length }
  })
  const totals = {
    uploadOnly: rows.length, actors: actors(rows), practicedLater: rows.filter((row) => row.practicedLater).length,
    shortUploads: rows.filter(isShort).length, practices: daily.reduce((sum, date) => sum + date.practices, 0),
  }
  return { rows, daily, totals }
}

/**
 * /ops/uploads — 영상 업로드는 끝났지만 아직 어떤 연습·챌린지에도 쓰이지 않은 업로드(업로드만 한 영상).
 *
 * 원본은 운영 API ops-core 의 `upload_only_rows` 다(acttub-platform ops-core.sql 11번). 판정 기준:
 * - upload_intents.status = 'finalized' 이고 연습 세션·연습·챌린지 참여작과 연결되지 않았다.
 * - 파기된 영상은 뺀다. 업로드 목적(코칭용인지 보관용인지)과 이미 끊긴 연결 이력은 알 수 없다.
 * 그래서 이 화면의 숫자는 "이탈"이나 "실패"가 아니라 "업로드 뒤 연습으로 아직 안 이어진 것"이다.
 *
 * 모바일 앱은 영상을 고르는 즉시 보관함에 올리고, '질문 받기'를 눌러야 연습(코칭)을 만든다.
 * 웹은 '질문 받기'를 눌러야 업로드도 시작하므로 이 목록에는 대부분 앱 업로드가 잡힌다.
 *
 * ⚠️ 재생 주소는 없다. 코어가 이 목록에 영상 id·재생 URL 을 싣지 않는다.
 */

export type UploadOnlyRow = {
  upload_intent_id: string
  created_at: string
  actor: string
  is_team: boolean
  platform: string
  device: string | null
  duration_ms: number | null
}

/** ops-core `sessions[]`(연습 세션) 중 이 화면이 쓰는 필드. */
export type PracticeRow = {
  created_at: string
  actor: string
  is_team: boolean
  platform: string
}

export type UploadOnlyFilters = {
  days: 7 | 14 | 30
  platform: '' | '앱' | '웹'
  includeTeam: boolean
}

export type UploadOnlyListRow = UploadOnlyRow & {
  /** 이 업로드 뒤에 같은 배우가 연습을 한 번이라도 시작했나. */
  practicedLater: boolean
  /** 같은 배우의 전체 연습 세션 수(코어가 준 범위 안). */
  practiceCount: number
}

export type UploadOnlyDay = {
  /** 한국 날짜 YYYY-MM-DD */
  date: string
  uploadOnly: number
  uploadOnlyActors: number
  practices: number
  /** 3초 미만 업로드 수 — 잘못 누름·테스트일 수 있다. */
  shortUploads: number
}

export type UploadOnlyView = {
  rows: UploadOnlyListRow[]
  daily: UploadOnlyDay[]
  totals: {
    uploadOnly: number
    actors: number
    practicedLater: number
    shortUploads: number
    practices: number
  }
}

export const SHORT_UPLOAD_MS = 3_000
const DAY_MS = 24 * 60 * 60 * 1000
const KST_OFFSET_MS = 9 * 60 * 60 * 1000

export function uploadOnlyFilters(params: URLSearchParams): UploadOnlyFilters {
  const rawDays = params.get('days')
  const days = rawDays === '7' ? 7 : rawDays === '30' ? 30 : 14
  const rawPlatform = params.get('platform')
  const platform = rawPlatform === '앱' || rawPlatform === '웹' ? rawPlatform : ''
  return { days, platform, includeTeam: params.has('team') }
}

/** '배우 1234abcd' · '1234abcd' 모두 8자리 소문자 가명으로. */
export function actorKey(actor: unknown): string {
  const match = String(actor ?? '').toLowerCase().match(/([0-9a-f]{8})\s*$/)
  return match ? match[1] : ''
}

function time(value: unknown): number {
  const parsed = new Date(String(value ?? '')).getTime()
  return Number.isNaN(parsed) ? Number.NaN : parsed
}

/** UTC ISO 시각 → 한국 날짜 YYYY-MM-DD */
export function kstDate(value: unknown): string {
  const at = time(value)
  if (Number.isNaN(at)) return ''
  return new Date(at + KST_OFFSET_MS).toISOString().slice(0, 10)
}

/** 오늘(한국)부터 거슬러 days 개 날짜, 최신 먼저. */
export function recentKstDates(now: number, days: number): string[] {
  const out: string[] = []
  for (let index = 0; index < days; index += 1) out.push(new Date(now + KST_OFFSET_MS - index * DAY_MS).toISOString().slice(0, 10))
  return out
}

export function formatDuration(ms: number | null | undefined): string {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms < 0) return '—'
  if (ms < 60_000) return `${(ms / 1000).toFixed(1)}초`
  const total = Math.round(ms / 1000)
  return `${Math.floor(total / 60)}분 ${total % 60}초`
}

export function buildUploadOnlyView(input: {
  uploads: UploadOnlyRow[]
  practices: PracticeRow[]
  filters: UploadOnlyFilters
  teamActors: Iterable<string>
  now: number
}): UploadOnlyView {
  const { filters } = input
  const team = new Set(Array.from(input.teamActors, (actor) => actorKey(actor)).filter(Boolean))
  const isTeam = (row: { is_team: boolean; actor: string }) => row.is_team === true || team.has(actorKey(row.actor))
  const keep = (row: { is_team: boolean; actor: string; platform: string }) =>
    (filters.includeTeam || !isTeam(row)) && (!filters.platform || row.platform === filters.platform)

  const dates = recentKstDates(input.now, filters.days)
  const inWindow = new Set(dates)

  const practices = input.practices.filter((row) => keep(row) && !Number.isNaN(time(row.created_at)))
  const practicesByActor = new Map<string, number[]>()
  for (const row of practices) {
    const key = actorKey(row.actor)
    if (!key) continue
    const list = practicesByActor.get(key) ?? []
    list.push(time(row.created_at))
    practicesByActor.set(key, list)
  }

  const rows: UploadOnlyListRow[] = input.uploads
    .filter((row) => keep(row) && inWindow.has(kstDate(row.created_at)))
    .map((row) => {
      const at = time(row.created_at)
      const times = practicesByActor.get(actorKey(row.actor)) ?? []
      return { ...row, practicedLater: times.some((t) => t >= at), practiceCount: times.length }
    })
    .sort((a, b) => time(b.created_at) - time(a.created_at) || String(b.upload_intent_id).localeCompare(String(a.upload_intent_id)))

  const isShort = (row: UploadOnlyRow) => typeof row.duration_ms === 'number' && row.duration_ms < SHORT_UPLOAD_MS

  const daily: UploadOnlyDay[] = dates.map((date) => {
    const dayRows = rows.filter((row) => kstDate(row.created_at) === date)
    return {
      date,
      uploadOnly: dayRows.length,
      uploadOnlyActors: new Set(dayRows.map((row) => actorKey(row.actor))).size,
      practices: practices.filter((row) => kstDate(row.created_at) === date).length,
      shortUploads: dayRows.filter(isShort).length,
    }
  })

  return {
    rows,
    daily,
    totals: {
      uploadOnly: rows.length,
      actors: new Set(rows.map((row) => actorKey(row.actor))).size,
      practicedLater: rows.filter((row) => row.practicedLater).length,
      shortUploads: rows.filter(isShort).length,
      practices: daily.reduce((sum, day) => sum + day.practices, 0),
    },
  }
}

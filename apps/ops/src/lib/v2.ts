/**
 * ops v2 — 스냅샷을 "그래서 뭘 하지?"에 답하는 화면 모델로 바꾼다.
 *
 * 원칙 (OPS-V2.md)
 * 1. 카드는 (a) 이번 스프린트 목표와 이어지거나 (b) 이상할 때 누가 움직여야 할 때만 둔다.
 * 2. 한 지표는 한 소스. 사용량은 운영 DB(core), 앱 설치는 GA4 앱, 웹 유입은 GA4 웹(+Cloudflare 참고).
 * 3. 팀 계정은 기본으로 뺀다.
 * 4. 숫자 옆에는 목표나 지난주를 붙이고, 판단(good/warn/bad)을 함께 낸다.
 * 5. 코어 숫자는 백업 덤프 시각(as_of) 기준이다. 화면에 그 시각을 적는다.
 *
 * 이 파일은 순수 함수만 둔다 — 네트워크·Astro 의존이 없어 스냅샷 하나로 테스트할 수 있다.
 */

export type Level = 'good' | 'warn' | 'bad' | 'info'

type Section = { ok: boolean; error?: string | null; data?: any }
type SnapshotLike = { generated_at: string; sections: Record<string, Section | undefined> }

/** 차트 색 — ops.css 팔레트와 같다. */
export const CHART_COLORS = {
  main: '#d6ff3e',
  good: '#4ade80',
  app: '#7aa2ff',
  web: '#49c7d3',
  warn: '#fbbf24',
  bad: '#f87171',
  gray: '#4b4b55',
  pace: '#8b8b95',
} as const

const DAY = 24 * 60 * 60 * 1000
const KST = 9 * 60 * 60 * 1000

export function kstDate(value: string | number | Date | null | undefined): string | null {
  if (value === null || value === undefined) return null
  const time = new Date(value).getTime()
  if (Number.isNaN(time)) return null
  return new Date(time + KST).toISOString().slice(0, 10)
}

export function addDays(day: string, days: number): string {
  const date = new Date(`${day}T00:00:00Z`)
  date.setUTCDate(date.getUTCDate() + days)
  return date.toISOString().slice(0, 10)
}

export function daysBetween(from: string, to: string): number {
  return Math.round((new Date(`${to}T00:00:00Z`).getTime() - new Date(`${from}T00:00:00Z`).getTime()) / DAY)
}

export function md(day: string | null | undefined): string {
  if (!day) return '—'
  const [, m, d] = day.split('-')
  return `${Number(m)}/${Number(d)}`
}

export function kstHm(value: string | null | undefined): string {
  if (!value) return '—'
  const time = new Date(value).getTime()
  if (Number.isNaN(time)) return '—'
  const iso = new Date(time + KST).toISOString()
  return `${Number(iso.slice(5, 7))}/${Number(iso.slice(8, 10))} ${iso.slice(11, 16)}`
}

export function pct(part: number | null | undefined, whole: number | null | undefined): number | null {
  if (typeof part !== 'number' || typeof whole !== 'number' || whole <= 0) return null
  return Math.round((part / whole) * 100)
}

const num = (value: unknown): number | null =>
  typeof value === 'number' && Number.isFinite(value) ? value : null

function ok(snapshot: SnapshotLike, name: string): any | null {
  const section = snapshot.sections[name]
  return section?.ok ? section.data ?? null : null
}

export type SessionRow = {
  practice_session_id: string
  created_at: string
  actor: string
  nth: number
  total: number
  is_team: boolean
  platform: string
  device: string
  signup_at: string
  status: string
  blockage_kind?: string | null
  has_summary?: boolean
  coach_session_id?: string | null
  coach_status?: string | null
  close_reason?: string | null
  turns_actor?: number | null
  turns_ai?: number | null
}

/** 코어 기준 시각. 백업 덤프면 as_of, 아니면 수집 시각. */
export function coreClock(snapshot: SnapshotLike) {
  const core = ok(snapshot, 'core') ?? {}
  const asOf: string = typeof core.as_of === 'string' ? core.as_of : snapshot.generated_at
  const asOfMs = new Date(asOf).getTime()
  const asOfDay = kstDate(asOf) ?? kstDate(snapshot.generated_at)!
  // as_of 가 새벽이면 그날은 몇 시간밖에 안 담겼다 — 하루 단위 지표는 전날까지로 본다.
  const basisDay = addDays(asOfDay, -1)
  const source = core.source === 'backup' ? `DB 백업 ${kstHm(asOf)} 기준` : core.source === 'live' ? `운영 DB ${kstHm(asOf)} 기준` : `DB ${kstHm(asOf)} 기준`
  return { asOf, asOfMs, asOfDay, basisDay, source }
}

export function realSessions(snapshot: SnapshotLike): SessionRow[] {
  const core = ok(snapshot, 'core')
  const rows: SessionRow[] = Array.isArray(core?.sessions) ? core.sessions : []
  return rows.filter((row) => row && !row.is_team && typeof row.created_at === 'string')
}

/** (fromMs, toMs] 사이에 코칭 세션을 만든 배우별 세션 수. */
function actorsWithin(rows: SessionRow[], fromMs: number, toMs: number) {
  const counts = new Map<string, number>()
  for (const row of rows) {
    const time = new Date(row.created_at).getTime()
    if (Number.isNaN(time) || time <= fromMs || time > toMs) continue
    counts.set(row.actor, (counts.get(row.actor) ?? 0) + 1)
  }
  return counts
}

function actorsBetween(rows: SessionRow[], fromDay: string, toDay: string) {
  const counts = new Map<string, number>()
  for (const row of rows) {
    const day = kstDate(row.created_at)
    if (!day || day < fromDay || day > toDay) continue
    counts.set(row.actor, (counts.get(row.actor) ?? 0) + 1)
  }
  return counts
}

/* ───────────── 1. 스프린트 목표 (Jira 에서 직접 읽는다) ───────────── */

export type Goal = {
  key: string
  label: string
  value: number | null
  target: number | null
  basis: string
  kind: 'level' | 'cumulative' | 'deadline'
  level: Level
  note?: string
}

export function parseSprintGoal(text: string, startDay: string) {
  const grab = (pattern: RegExp) => {
    const match = text.match(pattern)
    return match ? Number(match[1]) : null
  }
  const deadline = text.match(/(\d{1,2})\s*월\s*(\d{1,2})\s*일\s*까지\s*([^\n]+)/)
  const year = startDay.slice(0, 4)
  return {
    dau: grab(/DAU\s*[:：]?\s*(\d+)/i),
    wau: grab(/WAU\s*[:：]?\s*(\d+)/i),
    sessions: grab(/세션\s*수?\s*[:：]?\s*(\d+)/),
    reviews: grab(/리뷰\s*(\d+)\s*건/),
    deadline: deadline
      ? {
          day: `${year}-${deadline[1].padStart(2, '0')}-${deadline[2].padStart(2, '0')}`,
          label: deadline[3].trim(),
        }
      : null,
  }
}

function levelFor(kind: Goal['kind'], value: number | null, target: number | null, progress: number | null): Level {
  if (value === null || target === null || target <= 0) return 'info'
  const ratio = value / target
  if (kind === 'level') return ratio >= 1 ? 'good' : ratio >= 0.5 ? 'warn' : 'bad'
  // 누적 목표는 날짜 진도와 비교한다. 진도의 80% 이상이면 순항.
  const expected = Math.max(progress ?? 1, 0.05)
  return ratio >= expected * 0.8 ? 'good' : ratio >= expected * 0.4 ? 'warn' : 'bad'
}

export function deriveSprint(snapshot: SnapshotLike) {
  const jira = ok(snapshot, 'jira')
  const sprint = Array.isArray(jira?.active_sprints) ? jira.active_sprints[0] : null
  if (!sprint) return null
  const clock = coreClock(snapshot)
  const today = kstDate(snapshot.generated_at)!
  const start = kstDate(sprint.start_date)!
  const end = kstDate(sprint.end_date)!
  const span = Math.max(1, daysBetween(start, end))
  const progress = Math.min(1, Math.max(0, daysBetween(start, today) / span))
  const targets = parseSprintGoal(String(sprint.goal ?? ''), start)
  const rows = realSessions(snapshot)

  const basis = clock.basisDay
  const dau = actorsBetween(rows, basis, basis).size
  const wau = actorsWithin(rows, clock.asOfMs - 7 * DAY, clock.asOfMs).size
  const sessions = rows.filter((row) => {
    const day = kstDate(row.created_at)
    return day !== null && day >= start && day <= end
  }).length

  const review = ok(snapshot, 'review')
  const appReviews = (Array.isArray(review?.app?.recent) ? review.app.recent : []).filter(
    (item: any) => {
      const day = kstDate(item?.at)
      const smoke = /smoke|delete me/i.test(String(item?.text ?? '')) || item?.app_version === 't'
      return day !== null && day >= start && !smoke
    }
  ).length
  const webReviews = (Array.isArray(review?.respondents) ? review.respondents : []).filter((item: any) => {
    const day = typeof item?.at === 'string' ? item.at.slice(0, 10) : null
    return day !== null && day >= start
  }).length
  const reviews = review ? appReviews + webReviews : null

  const goals: Goal[] = []
  if (targets.dau !== null)
    goals.push({ key: 'dau', label: 'DAU', value: dau, target: targets.dau, basis: `${md(basis)} 하루`, kind: 'level', level: levelFor('level', dau, targets.dau, progress) })
  if (targets.wau !== null)
    goals.push({ key: 'wau', label: 'WAU', value: wau, target: targets.wau, basis: '최근 7일', kind: 'level', level: levelFor('level', wau, targets.wau, progress) })
  if (targets.sessions !== null)
    goals.push({ key: 'sessions', label: '총 세션', value: sessions, target: targets.sessions, basis: `${md(start)}~ 누적`, kind: 'cumulative', level: levelFor('cumulative', sessions, targets.sessions, progress) })
  if (targets.reviews !== null)
    goals.push({ key: 'reviews', label: '운영 리뷰', value: reviews, target: targets.reviews, basis: `${md(start)}~ 누적`, kind: 'cumulative', level: levelFor('cumulative', reviews, targets.reviews, progress) })
  if (targets.deadline) {
    const left = daysBetween(today, targets.deadline.day)
    goals.push({
      key: 'deadline',
      label: targets.deadline.label,
      value: left,
      target: null,
      basis: `${md(targets.deadline.day)}까지`,
      kind: 'deadline',
      level: left < 0 ? 'bad' : left <= 3 ? 'warn' : 'info',
      note: left >= 0 ? `D-${left}` : `${-left}일 지남`,
    })
  }

  const board: Array<{ status: string; count: number }> = Array.isArray(sprint.board)
    ? sprint.board.map((column: any) => ({ status: String(column.status), count: Array.isArray(column.tickets) ? column.tickets.length : 0 }))
    : []

  return {
    name: String(sprint.name ?? ''),
    start,
    end,
    progress,
    dayIndex: daysBetween(start, today) + 1,
    days: span + 1,
    goals,
    tickets: { total: num(sprint.total), done: num(sprint.done), incomplete: num(sprint.incomplete), board },
    boardUrl: typeof jira?.board_url === 'string' ? jira.board_url : null,
  }
}

/* ───────────── 2. 이번 주 핵심 지표 (북극성) ───────────── */

export function deriveWeek(snapshot: SnapshotLike) {
  const clock = coreClock(snapshot)
  const rows = realSessions(snapshot)
  const end = clock.asOfMs
  const now = actorsWithin(rows, end - 7 * DAY, end)
  const prev = actorsWithin(rows, end - 14 * DAY, end - 7 * DAY)
  const repeat = [...now.values()].filter((count) => count >= 2).length
  const repeatPrev = [...prev.values()].filter((count) => count >= 2).length
  const sessions = [...now.values()].reduce((sum, count) => sum + count, 0)
  const sessionsPrev = [...prev.values()].reduce((sum, count) => sum + count, 0)
  return {
    label: `최근 7일 · ~${kstHm(clock.asOf)}`,
    practiced: { value: now.size, prev: prev.size },
    repeat: { value: repeat, prev: repeatPrev },
    sessions: { value: sessions, prev: sessionsPrev },
    perActor: now.size ? Math.round((sessions / now.size) * 10) / 10 : null,
  }
}

/* ───────────── 3. 사용자 흐름 (7일 코호트 · 운영 DB) ───────────── */

const FUNNEL_STEPS = ['가입', '업로드 확정', '연습 세션', '분석 완료', '코치 대화', '대화 마무리'] as const
const STEP_LABEL: Record<string, string> = {
  가입: '가입',
  '업로드 확정': '영상 업로드',
  '연습 세션': '코칭 세션',
  '분석 완료': '분석 완료',
  '코치 대화': '코치 대화',
  '대화 마무리': '대화 마무리',
}

export type FunnelStep = { step: string; label: string; users: number; rate: number | null; fromTop: number | null }

export function funnelFrom(rows: any[] | undefined | null): FunnelStep[] {
  if (!Array.isArray(rows)) return []
  const byStep = new Map<string, number>()
  for (const row of rows) {
    const users = num(row?.users_real) ?? num(row?.users)
    if (typeof row?.step === 'string' && users !== null) byStep.set(row.step, users)
  }
  const steps: FunnelStep[] = []
  let top: number | null = null
  let prev: number | null = null
  for (const step of FUNNEL_STEPS) {
    const users = byStep.get(step)
    if (users === undefined) continue
    if (top === null) top = users
    steps.push({ step, label: STEP_LABEL[step] ?? step, users, rate: prev === null ? null : pct(users, prev), fromTop: pct(users, top) })
    prev = users
  }
  return steps
}

/** 가장 많이 잃는 단계 — 절대 인원 손실이 가장 큰 곳. */
export function biggestDrop(steps: FunnelStep[]) {
  let worst: { from: FunnelStep; to: FunnelStep; lost: number } | null = null
  for (let i = 1; i < steps.length; i++) {
    const lost = steps[i - 1].users - steps[i].users
    if (lost > 0 && (!worst || lost > worst.lost)) worst = { from: steps[i - 1], to: steps[i], lost }
  }
  return worst
}

export function deriveFunnels(snapshot: SnapshotLike) {
  const core = ok(snapshot, 'core')
  const byPlatform = core?.funnels_by_platform ?? {}
  const d7 = funnelFrom(core?.funnels?.d7)
  const all = funnelFrom(core?.funnels?.all)
  return {
    d7,
    all,
    d7App: funnelFrom(byPlatform?.d7?.['앱']),
    d7Web: funnelFrom(byPlatform?.d7?.['웹']),
    allApp: funnelFrom(byPlatform?.all?.['앱']),
    allWeb: funnelFrom(byPlatform?.all?.['웹']),
    drop: biggestDrop(d7),
    dropAll: biggestDrop(all),
  }
}

/* ───────────── 4. 이번 주 배우 (사람 단위) ───────────── */

export type ActorRow = {
  actor: string
  platform: string
  device: string
  signupDay: string | null
  isNew: boolean
  sessions: number
  lifetime: number
  lastAt: string
  last: {
    status: string
    coach: string
    turns: number | null
    coachSessionId: string | null
    practiceSessionId: string
  }
}

// 서버 종료 사유와 표시 이름은 docs/specs/practice/coach.md의 구분을 따른다.
const CLOSE_REASONS = new Map<string, { label: string; level: Level }>([
  ['exhausted', { label: '코치가 마무리', level: 'good' }],
  ['purpose_closed', { label: '목적별 코칭 완료', level: 'good' }],
  ['input_rejected', { label: '입력 거절', level: 'warn' }],
  ['limit', { label: '턴 한도로 끝', level: 'info' }],
  ['user_ended', { label: '배우가 끝냄', level: 'info' }],
  ['system_failure', { label: '종료 응답 생성 실패', level: 'bad' }],
  ['unknown', { label: '종료 사유 불명', level: 'warn' }],
])

export function closeReasonLabel(reason: string | null | undefined): string {
  if (typeof reason !== 'string') return ''
  return CLOSE_REASONS.get(reason)?.label ?? reason
}

export function coachOutcome(row: SessionRow): { label: string; level: Level } {
  if (row.status === 'failed') return { label: '분석 실패', level: 'bad' }
  if (!row.coach_session_id) return { label: '대화 안 시작', level: 'warn' }
  if (row.coach_status === 'open') return { label: '대화 중 멈춤', level: 'warn' }
  const reason = CLOSE_REASONS.get(row.close_reason ?? '')
  if (reason) return { ...reason }
  if (row.coach_status === 'closed') return { label: '마무리', level: 'good' }
  return { label: row.coach_status ?? '—', level: 'info' }
}

export function deriveActors(snapshot: SnapshotLike, days = 7): ActorRow[] {
  const clock = coreClock(snapshot)
  const from = clock.asOfMs - days * DAY
  const rows = realSessions(snapshot).filter((row) => new Date(row.created_at).getTime() >= from)
  const byActor = new Map<string, SessionRow[]>()
  for (const row of rows) byActor.set(row.actor, [...(byActor.get(row.actor) ?? []), row])
  const out: ActorRow[] = []
  for (const [actor, list] of byActor) {
    list.sort((a, b) => b.created_at.localeCompare(a.created_at))
    const last = list[0]
    const signupDay = kstDate(last.signup_at)
    out.push({
      actor,
      platform: last.platform,
      device: last.device,
      signupDay,
      isNew: signupDay !== null && new Date(last.signup_at).getTime() >= from,
      sessions: list.length,
      lifetime: Math.max(...list.map((row) => num(row.total) ?? 0)),
      lastAt: last.created_at,
      last: {
        status: coachOutcome(last).label,
        coach: coachOutcome(last).level,
        turns: num(last.turns_actor),
        coachSessionId: last.coach_session_id ?? null,
        practiceSessionId: last.practice_session_id,
      },
    })
  }
  return out.sort((a, b) => b.lastAt.localeCompare(a.lastAt))
}

/* ───────────── 5. 코칭 품질 ───────────── */

export function deriveCoaching(snapshot: SnapshotLike, days: number | null) {
  const clock = coreClock(snapshot)
  const from = days === null ? -Infinity : clock.asOfMs - days * DAY
  const rows = realSessions(snapshot).filter((row) => new Date(row.created_at).getTime() >= from)
  const outcomes = new Map<string, { label: string; level: Level; count: number }>()
  for (const row of rows) {
    const outcome = coachOutcome(row)
    const hit = outcomes.get(outcome.label)
    if (hit) hit.count++
    else outcomes.set(outcome.label, { ...outcome, count: 1 })
  }
  const withCoach = rows.filter((row) => row.coach_session_id)
  const turns = withCoach.map((row) => num(row.turns_actor)).filter((value): value is number => value !== null)
  const buckets = [
    { label: '0턴', test: (n: number) => n === 0 },
    { label: '1–2턴', test: (n: number) => n >= 1 && n <= 2 },
    { label: '3–5턴', test: (n: number) => n >= 3 && n <= 5 },
    { label: '6–8턴', test: (n: number) => n >= 6 && n <= 8 },
    { label: '9턴+', test: (n: number) => n >= 9 },
  ].map((bucket) => ({ label: bucket.label, count: turns.filter(bucket.test).length }))
  const closed = withCoach.filter((row) => row.coach_status === 'closed').length
  const stuck = withCoach.filter((row) => row.coach_status === 'open').length
  const blockage = new Map<string, number>()
  for (const row of rows) {
    const key = row.blockage_kind ?? '—'
    blockage.set(key, (blockage.get(key) ?? 0) + 1)
  }
  const core = ok(snapshot, 'core')
  const gap = core?.gap_stated ?? null
  return {
    sessions: rows.length,
    analyzed: rows.filter((row) => row.status === 'analyzed').length,
    failed: rows.filter((row) => row.status === 'failed').length,
    withCoach: withCoach.length,
    closed,
    stuck,
    closeRate: pct(closed, withCoach.length),
    avgTurns: turns.length ? Math.round((turns.reduce((a, b) => a + b, 0) / turns.length) * 10) / 10 : null,
    turnBuckets: buckets,
    outcomes: [...outcomes.values()].sort((a, b) => b.count - a.count),
    blockage: [...blockage.entries()].map(([label, count]) => ({ label, count })).sort((a, b) => b.count - a.count),
    selfSentence: gap ? { h24: num(gap.h24), d7: num(gap.d7), all: num(gap.all) } : null,
    recent: rows.slice().sort((a, b) => b.created_at.localeCompare(a.created_at)),
  }
}

/* ───────────── 6. 주간 추세 (사람 단위, 6주) ───────────── */

export function deriveWeekly(snapshot: SnapshotLike, weeks = 6) {
  const clock = coreClock(snapshot)
  const core = ok(snapshot, 'core')
  const rows = realSessions(snapshot)
  const daily: any[] = Array.isArray(core?.daily_active) ? core.daily_active : []
  const firstSeen = new Map<string, number>()
  for (const row of rows) {
    const time = new Date(row.created_at).getTime()
    if (!firstSeen.has(row.actor) || time < firstSeen.get(row.actor)!) firstSeen.set(row.actor, time)
  }
  const out = []
  for (let w = weeks - 1; w >= 0; w--) {
    const toMs = clock.asOfMs - 7 * w * DAY
    const fromMs = toMs - 7 * DAY
    // 가입은 일 단위 데이터라 as_of 가 걸친 날은 뒤 주에 넣지 않는다 — 주끼리 겹치지 않게.
    const from = kstDate(fromMs)!
    const to = addDays(kstDate(toMs)!, -1)
    const actors = actorsWithin(rows, fromMs, toMs)
    const returning = [...actors.keys()].filter((actor) => (firstSeen.get(actor) ?? toMs) <= fromMs).length
    // daily_active 는 42일만 온다 — 그보다 앞선 주의 가입은 모른다(0 이 아니라 null).
    const covered = daily.length > 0 && daily[0].date <= from
    const signupRows = daily.filter((row) => row.date >= from && row.date <= to)
    const signups = covered ? signupRows.reduce((sum, row) => sum + (num(row.signups_real) ?? 0), 0) : null
    const weekRows = rows.filter((row) => {
      const time = new Date(row.created_at).getTime()
      return time > fromMs && time <= toMs
    })
    const withCoach = weekRows.filter((row) => row.coach_session_id)
    const turns = withCoach.map((row) => num(row.turns_actor)).filter((value): value is number => value !== null)
    out.push({
      from,
      to,
      signups,
      practiced: actors.size,
      repeat: [...actors.values()].filter((count) => count >= 2).length,
      returning,
      sessions: weekRows.length,
      closed: withCoach.filter((row) => row.coach_status === 'closed').length,
      stuck: withCoach.filter((row) => row.coach_status === 'open').length,
      other: weekRows.length - withCoach.filter((row) => row.coach_status === 'closed' || row.coach_status === 'open').length,
      closeRate: pct(withCoach.filter((row) => row.coach_status === 'closed').length, withCoach.length),
      avgTurns: turns.length ? Math.round((turns.reduce((a, b) => a + b, 0) / turns.length) * 10) / 10 : null,
    })
  }
  return out
}

/** 일별 42일 — 차트용. as_of 가 걸친 날(새벽까지만 담김)은 빼고 전날까지. */
export function deriveDaily(snapshot: SnapshotLike, days = 42) {
  const clock = coreClock(snapshot)
  const core = ok(snapshot, 'core')
  const app = ok(snapshot, 'app')
  const edge = ok(snapshot, 'edge')
  const rows = realSessions(snapshot)
  const byDate = <T,>(list: any, key = 'date') => {
    const map = new Map<string, T>()
    for (const row of Array.isArray(list) ? list : []) if (typeof row?.[key] === 'string') map.set(row[key], row)
    return map
  }
  const daily = byDate<any>(core?.daily_active)
  const appActive = byDate<any>(app?.active?.days)
  const edgeDays = byDate<any>(edge?.days)
  const perDay = new Map<string, { actors: Map<string, number>; sessions: number }>()
  // 배우마다 처음 코칭한 날(KST) — 재방문 = 그날 전에도 코칭한 적 있는 배우.
  const firstDay = new Map<string, string>()
  for (const row of rows) {
    const day = kstDate(row.created_at)
    if (!day) continue
    const hit = perDay.get(day) ?? { actors: new Map<string, number>(), sessions: 0 }
    hit.actors.set(row.actor, (hit.actors.get(row.actor) ?? 0) + 1)
    hit.sessions++
    perDay.set(day, hit)
    const seen = firstDay.get(row.actor)
    if (!seen || day < seen) firstDay.set(row.actor, day)
  }
  const out = []
  for (let i = days - 1; i >= 0; i--) {
    const date = addDays(clock.basisDay, -i)
    const d = daily.get(date)
    const signups = d ? num(d.signups_real) : null
    const signupsApp = d ? num(d.signups_app_real) : null
    out.push({
      date,
      signups,
      signupsApp,
      signupsWeb: signups !== null && signupsApp !== null ? Math.max(0, signups - signupsApp) : null,
      practiced: perDay.get(date)?.actors.size ?? 0,
      repeat: [...(perDay.get(date)?.actors.values() ?? [])].filter((count) => count >= 2).length,
      returning: [...(perDay.get(date)?.actors.keys() ?? [])].filter((actor) => (firstDay.get(actor) ?? date) < date).length,
      sessions: perDay.get(date)?.sessions ?? 0,
      appActive: num(appActive.get(date)?.users),
      webDevices: num(edgeDays.get(date)?.devices),
      downloads: num(edgeDays.get(date)?.downloads),
    })
  }
  return out
}

/** 스프린트 번업 — 누적 코칭 세션과 목표 페이스. */
export function deriveBurnup(snapshot: SnapshotLike) {
  const sprint = deriveSprint(snapshot)
  const target = sprint?.goals.find((goal) => goal.key === 'sessions')?.target ?? null
  if (!sprint || target === null) return null
  const clock = coreClock(snapshot)
  const rows = realSessions(snapshot)
  const days = []
  let cumulative = 0
  for (let i = 0; i < sprint.days; i++) {
    const date = addDays(sprint.start, i)
    const count = rows.filter((row) => kstDate(row.created_at) === date).length
    cumulative += count
    days.push({
      date,
      actual: date <= clock.asOfDay ? cumulative : null,
      pace: Math.round((target * (i + 1)) / sprint.days),
    })
  }
  return { target, days, partialDay: clock.asOfDay }
}

/* ───────────── 7. 이상 신호 · 데이터 품질 ───────────── */

export type Alert = { level: Level; title: string; detail: string; action?: string }

export function deriveAlerts(snapshot: SnapshotLike, baseAlarms: string[] = [], now = Date.now()): Alert[] {
  const alerts: Alert[] = []
  const clock = coreClock(snapshot)
  const generated = new Date(snapshot.generated_at).getTime()
  if (!Number.isNaN(generated) && now - generated > 45 * 60 * 1000) {
    alerts.push({ level: 'bad', title: '수집이 멈췄다', detail: `마지막 수집 ${kstHm(snapshot.generated_at)} · 15분마다 돌아야 한다`, action: '시스템 → 수집 상태 확인, Cloud Run Job ops-collect 로그' })
  }
  const coreData = ok(snapshot, 'core')
  if (typeof coreData?.live_error === 'string') {
    alerts.push({ level: 'warn', title: '운영 DB 바로 읽기 실패 · 백업 값을 보는 중', detail: `${coreData.live_error} · 숫자가 ${clock.source}다`, action: '운영 API /v2/admin/ops-core 와 Vercel ACTTUB_ADMIN_TOKEN 확인' })
  }
  if (!Number.isNaN(clock.asOfMs) && now - clock.asOfMs > 30 * 60 * 60 * 1000) {
    alerts.push({ level: 'warn', title: 'DB 백업이 오래됐다', detail: `${clock.source} · 하루 한 번 새로 떠야 한다`, action: '홈서버 백업 작업 확인' })
  }
  for (const alarm of baseAlarms) {
    alerts.push({ level: /미연결|실패|이상|못 읽음/.test(alarm) ? 'bad' : 'warn', title: alarm, detail: '기존 감시 항목', action: '시스템 페이지' })
  }

  // 앱이 센 분석 실패와 서버가 기록한 실패가 다르면 — 서버에 닿기 전에 끊긴 실패다.
  const app = ok(snapshot, 'app')
  const appFailed = num(app?.analysis?.d7?.failed)
  const core = ok(snapshot, 'core')
  const allRows: SessionRow[] = Array.isArray(core?.sessions) ? core.sessions : []
  const serverFailed = allRows.filter(
    (row) => row?.status === 'failed' && clock.asOfMs - new Date(row.created_at).getTime() <= 7 * DAY
  ).length
  if (appFailed !== null && appFailed > serverFailed) {
    alerts.push({
      level: 'bad',
      title: `앱 분석 실패 ${appFailed}건 · 서버 기록은 ${serverFailed}건`,
      detail: '최근 7일 GA4 앱 이벤트(analysis_failed) 기준 · 서버에 닿기 전에 실패했거나 팀 테스트가 섞였다',
      action: 'GA4 DebugView/앱 로그에서 실패 사유 확인',
    })
  }

  const play = snapshot.sections.play
  if (play && !play.ok) {
    alerts.push({ level: 'warn', title: 'Play 스토어 지표 미연결', detail: String(play.error ?? ''), action: 'Play Console에서 서비스 계정 권한 확인' })
  }
  const tokens = ok(snapshot, 'tokens')
  for (const token of Array.isArray(tokens?.items) ? tokens.items : []) {
    if (num(token?.days_remaining) !== null && token.days_remaining <= 14) {
      alerts.push({ level: 'bad', title: `${token.name} ${token.days_remaining}일 뒤 만료`, detail: '만료되면 화면이 조용히 옛 숫자에 멈춘다', action: 'README "토큰이 만료되면"' })
    }
  }
  const order: Record<Level, number> = { bad: 0, warn: 1, info: 2, good: 3 }
  const seen = new Set<string>()
  return alerts
    .filter((alert) => (seen.has(alert.title) ? false : (seen.add(alert.title), true)))
    .sort((a, b) => order[a.level] - order[b.level])
}

/** 소스끼리 어긋나는 곳 — 시스템 페이지의 "데이터 품질" 목록. */
export function deriveDataQuality(snapshot: SnapshotLike) {
  const out: Array<{ level: Level; title: string; detail: string }> = []
  const core = ok(snapshot, 'core')
  const jira = ok(snapshot, 'jira')
  const jiraSprint = Array.isArray(jira?.active_sprints) ? jira.active_sprints[0]?.name : null
  if (core?.sprint_goal?.sprint && jiraSprint && core.sprint_goal.sprint !== jiraSprint) {
    out.push({ level: 'warn', title: `수집기 스프린트 목표가 ${core.sprint_goal.sprint}에 멈춤`, detail: `Jira 활성 스프린트는 ${jiraSprint}. v2 화면은 Jira 목표를 직접 읽으므로 영향 없음 · 수집기의 sprint_goal 은 정리 대상` })
  }
  const amp = ok(snapshot, 'amplitude')
  const ampCreated = Array.isArray(amp?.funnel?.steps)
    ? amp.funnel.steps.find((step: any) => step?.event === 'practice_session_created')?.users ?? null
    : null
  const week = deriveWeek(snapshot)
  if (ampCreated !== null && week.practiced.value > 0 && ampCreated < week.practiced.value) {
    out.push({ level: 'bad', title: `Amplitude 코칭 세션 만들기 ${ampCreated}명 · DB는 ${week.practiced.value}명`, detail: '최근 7일 · 앱 이벤트가 Amplitude로 안 들어온다. v2는 Amplitude를 쓰지 않는다' })
  }
  const edge = ok(snapshot, 'edge')
  const funnel = ok(snapshot, 'funnel')
  const cfYesterday = num(edge?.yesterday?.devices)
  const gaYesterday = Array.isArray(funnel?.visits)
    ? num(funnel.visits.find((row: any) => row?.host === 'acttub.com')?.yesterday_users)
    : null
  if (cfYesterday !== null && gaYesterday !== null && cfYesterday > Math.max(10, gaYesterday * 5)) {
    out.push({ level: 'warn', title: `어제 웹 방문 Cloudflare ${cfYesterday}대 · GA4 ${gaYesterday}명`, detail: 'Cloudflare 는 IP 수라 봇·크롤러가 섞이고 GA4 는 동의한 사람만 센다. 둘 다 추세만 본다' })
  }
  const nullReasons = Array.isArray(core?.close_reasons)
    ? core.close_reasons.filter((row: any) => row?.reason === '진행 중' || row?.reason === '사유 없음').reduce((sum: number, row: any) => sum + (num(row.count) ?? 0), 0)
    : 0
  if (nullReasons > 0) {
    out.push({ level: 'info', title: `코치 대화 ${nullReasons}건이 종료 사유 없음/진행 중`, detail: '끝나지 않은 대화가 영원히 "진행 중"으로 남는다. v2는 열린 채 남은 대화를 "대화 중 멈춤"으로 센다(백업 직전에 시작한 대화도 섞일 수 있다)' })
  }
  if (core?.gap_stated && num(core.gap_stated.all) === 0) {
    out.push({ level: 'info', title: '자기 문장(놓친 생각 말함) 전 기간 0', detail: '지금 코치 흐름에서 기록되지 않는 것으로 보인다 · SOMA-510 측정 전에 기록 경로 확인' })
  }
  return out
}

/** 구역별 수집 상태 — 시스템 페이지. */
export function deriveCollection(snapshot: SnapshotLike) {
  const stamp = (data: any): string | null => {
    for (const key of ['fetched_at', 'as_of', 'today_fetched_at']) if (typeof data?.[key] === 'string') return data[key]
    return null
  }
  return Object.entries(snapshot.sections).map(([name, section]) => ({
    name,
    ok: Boolean(section?.ok),
    error: section?.error ?? null,
    at: section?.ok ? stamp(section.data) ?? snapshot.generated_at : null,
  }))
}

/* ───────────── 8. 유입 ───────────── */

export function deriveAcquisition(snapshot: SnapshotLike) {
  const funnel = ok(snapshot, 'funnel')
  const edge = ok(snapshot, 'edge')
  const app = ok(snapshot, 'app')
  const core = ok(snapshot, 'core')
  const ads = ok(snapshot, 'ads')
  const traffic = ok(snapshot, 'traffic')

  const visits = Array.isArray(funnel?.visits) ? funnel.visits : []
  const main = visits.find((row: any) => row?.host === 'acttub.com') ?? null
  const mediums = (Array.isArray(funnel?.mediums) ? funnel.mediums : [])
    .filter((row: any) => row?.host === 'acttub.com')
    .map((row: any) => ({ medium: String(row.medium), users: num(row.seven_days_users) ?? 0, sessions: num(row.seven_days_sessions) ?? 0 }))
    .sort((a: any, b: any) => b.users - a.users)

  const edgeDays: any[] = Array.isArray(edge?.days) ? edge.days : []
  const today = kstDate(snapshot.generated_at)!
  const past = edgeDays.filter((row) => row.date < today).slice(-7)
  const sum = (rows: any[], key: string) => rows.reduce((total, row) => total + (num(row?.[key]) ?? 0), 0)

  const browsers = Array.isArray(core?.device_funnel?.by_browser) ? core.device_funnel.by_browser : []
  const signupPaths = browsers
    .map((row: any) => ({ label: String(row.browser), signups: num(row.signups) ?? 0, uploaded: num(row.uploaded) ?? 0, rate: pct(num(row.uploaded), num(row.signups)) }))
    .sort((a: any, b: any) => b.signups - a.signups)

  const sideProjects = Array.isArray(traffic?.pageviews) ? traffic.pageviews : []
  return {
    ga4: main ? { users7: num(main.seven_days_users), sessions7: num(main.seven_days_sessions), usersYesterday: num(main.yesterday_users) } : null,
    mediums,
    cloudflare: past.length ? { devices7: sum(past, 'devices'), visits7: sum(past, 'visits'), downloads7: sum(past, 'downloads'), days: past } : null,
    installs: app?.installs
      ? { new7: num(app.installs.first_open_7d), removed7: num(app.installs.app_remove_7d), new28: num(app.installs.first_open_28d), platforms: Array.isArray(app.platforms) ? app.platforms : [] }
      : null,
    signupPaths,
    ads: ads ? { spend7: num(ads.totals_7d?.spend), spendAll: num(ads.totals?.spend), installsAll: num(ads.totals?.app_installs), clicksAll: num(ads.totals?.link_clicks) } : null,
    sideProjects7: sideProjects.reduce((total: number, row: any) => total + (num(row?.pageviews_7d) ?? 0), 0),
    ga4Warning: typeof funnel?.warning === 'string' ? funnel.warning : null,
  }
}

/* ───────────── 한 번에 ───────────── */

export function deriveV2(snapshot: SnapshotLike, baseAlarms: string[] = [], now = Date.now()) {
  const clock = coreClock(snapshot)
  const sprint = deriveSprint(snapshot)
  const week = deriveWeek(snapshot)
  const funnels = deriveFunnels(snapshot)
  const actors = deriveActors(snapshot)
  const alerts = deriveAlerts(snapshot, baseAlarms, now)
  const app = ok(snapshot, 'app')
  const headline = headlineFor(funnels, week)
  return {
    clock,
    sprint,
    week,
    funnels,
    actors,
    alerts,
    headline,
    installs7: num(app?.installs?.first_open_7d),
    installs28: num(app?.installs?.first_open_28d),
  }
}

/** 개요 맨 위 한 줄 — 지금 가장 큰 문제. */
export function headlineFor(funnels: ReturnType<typeof deriveFunnels>, week: ReturnType<typeof deriveWeek>) {
  const drop = funnels.drop
  if (drop && drop.from.users > 0) {
    const rate = pct(drop.to.users, drop.from.users)
    return {
      text: `최근 7일 ${drop.from.label} ${drop.from.users}명 중 ${drop.to.users}명(${rate}%)만 ${drop.to.label}까지 갔다`,
      sub: `가장 많이 잃는 단계 · ${drop.lost}명이 여기서 멈췄다`,
    }
  }
  if (week.practiced.value === 0) return { text: '최근 7일 코칭한 배우가 없다', sub: '가입은 있는데 코칭으로 이어지지 않는다' }
  return null
}

/* ───────────── 9. 묶어서 보기 (지표 × 단위 × 기준) ───────────── */

export type GroupBy = 'none' | 'platform' | 'device' | 'stage' | 'blockage' | 'outcome'
export type GroupMetric = 'actors' | 'sessions' | 'signups'
export type GroupUnit = 'week' | 'day'
export type GroupPlatform = 'all' | '앱' | '웹'

export const GROUP_BY_LABEL: Record<GroupBy, string> = {
  none: '묶지 않음',
  platform: '앱 / 웹',
  device: '기기',
  stage: '처음 / 다시',
  blockage: '막힘 종류',
  outcome: '대화 결과',
}
export const GROUP_METRIC_LABEL: Record<GroupMetric, string> = {
  actors: '코칭한 배우',
  sessions: '코칭 세션',
  signups: '가입',
}

const OUTCOME_COLOR: Record<string, string> = {
  마무리: CHART_COLORS.good,
  '코치가 마무리': '#22c55e',
  '대화 중 멈춤': CHART_COLORS.warn,
  '배우가 끝냄': CHART_COLORS.app,
  '턴 한도로 끝': '#a78bfa',
  '대화 안 시작': '#fb923c',
  '분석 실패': CHART_COLORS.bad,
}
const NAMED_COLOR: Record<string, string> = {
  앱: CHART_COLORS.app,
  웹: CHART_COLORS.web,
  '처음 온 배우': CHART_COLORS.main,
  '돌아온 배우': CHART_COLORS.good,
  '첫 코칭': CHART_COLORS.main,
  '다시 코칭': CHART_COLORS.good,
  전체: CHART_COLORS.main,
  기타: CHART_COLORS.gray,
  ...OUTCOME_COLOR,
}
const PALETTE = ['#d6ff3e', '#7aa2ff', '#49c7d3', '#4ade80', '#fbbf24', '#f87171', '#a78bfa', '#fb923c']

export function parseGroupParams(params: URLSearchParams, defaults: Partial<{ metric: GroupMetric; unit: GroupUnit; by: GroupBy; platform: GroupPlatform }> = {}) {
  const pick = <T extends string>(value: string | null, allowed: readonly T[], fallback: T): T =>
    value !== null && (allowed as readonly string[]).includes(value) ? (value as T) : fallback
  const metric = pick(params.get('g_metric'), ['actors', 'sessions', 'signups'] as const, defaults.metric ?? 'actors')
  const unit = pick(params.get('g_unit'), ['week', 'day'] as const, defaults.unit ?? 'week')
  let by = pick(params.get('g_by'), ['none', 'platform', 'device', 'stage', 'blockage', 'outcome'] as const, defaults.by ?? 'platform')
  const platform = pick(params.get('g_plat'), ['all', '앱', '웹'] as const, defaults.platform ?? 'all')
  // 가입은 일별 앱/웹 합계만 있다 — 다른 기준으로는 못 묶는다.
  if (metric === 'signups' && by !== 'none' && by !== 'platform') by = 'platform'
  return { metric, unit, by, platform }
}

type Bucket = { label: string; from: number; to: number; days: string[] }

function buckets(clock: ReturnType<typeof coreClock>, unit: GroupUnit): Bucket[] {
  const out: Bucket[] = []
  if (unit === 'week') {
    for (let w = 9; w >= 0; w--) {
      const to = clock.asOfMs - 7 * w * DAY
      const from = to - 7 * DAY
      const firstDay = kstDate(from)!
      const days = Array.from({ length: 7 }, (_, i) => addDays(firstDay, i))
      out.push({ label: md(firstDay), from, to, days })
    }
  } else {
    for (let i = 41; i >= 0; i--) {
      const day = addDays(clock.basisDay, -i)
      const from = new Date(`${day}T00:00:00+09:00`).getTime()
      out.push({ label: md(day), from: from - 1, to: from + DAY - 1, days: [day] })
    }
  }
  return out
}

export function deriveGrouped(snapshot: SnapshotLike, options: ReturnType<typeof parseGroupParams>) {
  const { metric, unit, by, platform } = options
  const clock = coreClock(snapshot)
  const list = buckets(clock, unit)
  const labels = list.map((bucket) => bucket.label)
  const counts = new Map<string, number[]>()
  const add = (group: string, index: number, value = 1) => {
    if (!counts.has(group)) counts.set(group, labels.map(() => 0))
    counts.get(group)![index] += value
  }
  let note = ''

  if (metric === 'signups') {
    const core = ok(snapshot, 'core')
    const daily = new Map<string, any>()
    for (const row of Array.isArray(core?.daily_active) ? core.daily_active : []) daily.set(row.date, row)
    const firstCovered = [...daily.keys()].sort()[0] ?? null
    list.forEach((bucket, index) => {
      for (const day of bucket.days) {
        const row = daily.get(day)
        if (!row) continue
        const total = num(row.signups_real) ?? 0
        const app = num(row.signups_app_real) ?? 0
        const web = Math.max(0, total - app)
        if (by === 'platform') {
          if (platform !== '웹') add('앱', index, app)
          if (platform !== '앱') add('웹', index, web)
        } else {
          add('전체', index, platform === '앱' ? app : platform === '웹' ? web : total)
        }
      }
    })
    note = `가입은 운영 DB 일별 합계(${firstCovered ? md(firstCovered) : '—'}부터)라 앱/웹으로만 나눌 수 있다.`
  } else {
    const rows = realSessions(snapshot).filter((row) => platform === 'all' || row.platform === platform)
    const firstSeen = new Map<string, number>()
    for (const row of realSessions(snapshot)) {
      const time = new Date(row.created_at).getTime()
      if (!firstSeen.has(row.actor) || time < firstSeen.get(row.actor)!) firstSeen.set(row.actor, time)
    }
    const groupOf = (row: SessionRow, bucket: Bucket): string => {
      switch (by) {
        case 'platform': return row.platform || '—'
        case 'device': return row.device || '—'
        case 'blockage': return row.blockage_kind ?? '—'
        case 'outcome': return coachOutcome(row).label
        case 'stage':
          return metric === 'actors'
            ? (firstSeen.get(row.actor) ?? 0) > bucket.from ? '처음 온 배우' : '돌아온 배우'
            : row.nth === 1 ? '첫 코칭' : '다시 코칭'
        default: return '전체'
      }
    }
    list.forEach((bucket, index) => {
      const inBucket = rows
        .filter((row) => {
          const time = new Date(row.created_at).getTime()
          return time > bucket.from && time <= bucket.to
        })
        .sort((a, b) => a.created_at.localeCompare(b.created_at))
      if (metric === 'sessions') {
        for (const row of inBucket) add(groupOf(row, bucket), index)
      } else {
        // 사람은 한 칸에 한 번만 센다 — 그 기간 마지막 세션의 기준으로.
        const last = new Map<string, SessionRow>()
        for (const row of inBucket) last.set(row.actor, row)
        for (const row of last.values()) add(groupOf(row, bucket), index)
      }
    })
    if (metric === 'actors' && by !== 'none' && by !== 'stage') note = '한 사람은 한 칸에 한 번만 센다 — 그 기간 마지막 세션 기준.'
    if (by === 'stage') note = metric === 'actors' ? '처음 온 배우 = 그 기간에 첫 코칭을 한 사람.' : '첫 코칭 = 그 배우의 첫 번째 코칭 세션.'
  }

  // 큰 묶음부터, 여섯 번째부터는 기타로 합친다.
  let groups = [...counts.entries()]
    .map(([name, values]) => ({ name, values, total: values.reduce((a, b) => a + b, 0) }))
    .sort((a, b) => b.total - a.total)
  if (groups.length > 6) {
    const rest = groups.slice(5)
    groups = [
      ...groups.slice(0, 5),
      { name: '기타', values: labels.map((_, i) => rest.reduce((sum, g) => sum + g.values[i], 0)), total: rest.reduce((sum, g) => sum + g.total, 0) },
    ]
  }
  const grand = groups.reduce((sum, g) => sum + g.total, 0)
  const colored = groups.map((group, index) => ({
    ...group,
    color: NAMED_COLOR[group.name] ?? PALETTE[index % PALETTE.length],
    share: pct(group.total, grand),
    recent: group.values.at(-1) ?? 0,
    previous: group.values.at(-2) ?? 0,
  }))
  return { labels, groups: colored, grand, note, unit, metric, by, platform }
}

/* ───────────── 10. 코호트 — 들어온 주별로 몇 명이 남았나 ───────────── */

export type CohortBasis = 'first' | 'signup'
export type CohortUnit = 'week' | 'day'
export type PromptChange = { date: string; sha: string; title: string; pr: number | null }

/** KST 날짜가 속한 주의 월요일. */
export function mondayOf(day: string): string {
  const date = new Date(`${day}T00:00:00Z`)
  const weekday = (date.getUTCDay() + 6) % 7 // 월=0 … 일=6
  return addDays(day, -weekday)
}

export function parseCohortBasis(params: URLSearchParams): CohortBasis {
  return params.get('c_basis') === 'signup' ? 'signup' : 'first'
}

export function parseCohortUnit(params: URLSearchParams): CohortUnit {
  return params.get('c_unit') === 'day' ? 'day' : 'week'
}

const WEEKDAY = ['일', '월', '화', '수', '목', '금', '토']

/**
 * unit=week: 월~일 주 단위, 전체 기간.
 * unit=day: KST 하루 단위, 최근 dayCount 일의 코호트만(표가 너무 넓어지지 않게). 칸은 그날 · +1일 · +2일 …
 * 변수 이름의 week 는 "한 칸(주 또는 일)"을 뜻한다.
 */
export function deriveCohorts(snapshot: SnapshotLike, basis: CohortBasis, promptChanges: PromptChange[] = [], unit: CohortUnit = 'week', dayCount = 28) {
  const clock = coreClock(snapshot)
  const core = ok(snapshot, 'core')
  const rows = realSessions(snapshot)
  const step = unit === 'week' ? 7 : 1
  const bucketOf = (day: string) => (unit === 'week' ? mondayOf(day) : day)
  const currentWeek = bucketOf(clock.asOfDay)

  type Actor = { first: string; signup: string | null; weeks: Set<string>; lastMs: number; total: number }
  const actors = new Map<string, Actor>()
  for (const row of rows) {
    const day = kstDate(row.created_at)
    if (!day) continue
    const time = new Date(row.created_at).getTime()
    const actor = actors.get(row.actor) ?? { first: day, signup: kstDate(row.signup_at), weeks: new Set<string>(), lastMs: 0, total: 0 }
    if (day < actor.first) actor.first = day
    actor.weeks.add(bucketOf(day))
    actor.lastMs = Math.max(actor.lastMs, time)
    actor.total = Math.max(actor.total, num(row.total) ?? 0, actor.weeks.size)
    actors.set(row.actor, actor)
  }

  // 가입 코호트의 크기는 일별 가입 합계에서 온다 — 42일 밖의 주는 모른다.
  const signupsByDay = new Map<string, number>()
  for (const row of Array.isArray(core?.daily_active) ? core.daily_active : []) {
    if (typeof row?.date === 'string') signupsByDay.set(row.date, num(row.signups_real) ?? 0)
  }
  const signupCovered = (week: string) => Array.from({ length: step }, (_, i) => addDays(week, i)).every((day) => day > clock.asOfDay || signupsByDay.has(day))
  const signupSize = (week: string) =>
    signupCovered(week) ? Array.from({ length: step }, (_, i) => signupsByDay.get(addDays(week, i)) ?? 0).reduce((a, b) => a + b, 0) : null

  const byCohort = new Map<string, Actor[]>()
  for (const actor of actors.values()) {
    const anchor = basis === 'first' ? actor.first : actor.signup ?? actor.first
    const week = bucketOf(anchor)
    byCohort.set(week, [...(byCohort.get(week) ?? []), actor])
  }
  const weeks = [...byCohort.keys()].sort()
  let firstWeek = weeks[0] ?? currentWeek
  if (unit === 'day') {
    const windowStart = addDays(currentWeek, -(dayCount - 1))
    if (firstWeek < windowStart) firstWeek = windowStart
  }
  const allWeeks: string[] = []
  for (let week = firstWeek; week <= currentWeek; week = addDays(week, step)) allWeeks.push(week)

  const weekAgo = clock.asOfMs - 7 * DAY
  const cohorts = allWeeks.map((week) => {
    const members = byCohort.get(week) ?? []
    const size = basis === 'signup' ? signupSize(week) : members.length
    const denominator = basis === 'signup' ? size ?? null : members.length
    const span = Math.round(daysBetween(week, currentWeek) / step)
    const cells = Array.from({ length: span + 1 }, (_, k) => {
      const target = addDays(week, step * k)
      const count = members.filter((actor) => actor.weeks.has(target)).length
      return { count, pct: denominator ? pct(count, denominator) : null, partial: target === currentWeek }
    })
    const now = members.filter((actor) => actor.lastMs > weekAgo).length
    const repeat = members.filter((actor) => actor.total >= 2).length
    const prompts = promptChanges.filter((change) => change.date >= week && change.date <= addDays(week, step - 1))
    return {
      week,
      label: unit === 'week' ? `${md(week)}~${md(addDays(week, 6))}` : `${md(week)} ${WEEKDAY[new Date(`${week}T00:00:00Z`).getUTCDay()]}`,
      size,
      practiced: members.length,
      cells,
      now,
      nowPct: denominator ? pct(now, denominator) : null,
      repeat,
      repeatPct: members.length ? pct(repeat, members.length) : null,
      prompts,
      current: week === currentWeek,
    }
  })
  const maxSpan = Math.max(0, ...cohorts.map((cohort) => cohort.cells.length - 1))
  const latestPrompt = promptChanges.map((change) => change.date).sort().at(-1) ?? null
  // 위 숫자는 표에 보이는 칸과 상관없이 전체 배우 기준 — 일 단위에서 최근 며칠만 보여도 같다.
  const everyone = [...actors.values()]
  return {
    basis,
    unit,
    currentWeek,
    asOf: clock.asOf,
    maxSpan,
    cohorts,
    latestPrompt,
    totals: {
      practiced: everyone.length,
      now: everyone.filter((actor) => actor.lastMs > weekAgo).length,
      repeat: everyone.filter((actor) => actor.total >= 2).length,
    },
  }
}

/** 다음 주에도 코칭한 비율(+1주) — 다음 주가 끝난 코호트만, 인원 가중. */
export function nextWeekReturn(data: ReturnType<typeof deriveCohorts>) {
  const settled = data.cohorts.filter((cohort) => cohort.cells.length > 2 || (cohort.cells.length === 2 && !cohort.cells[1].partial))
  const usable = settled.filter((cohort) => data.basis === 'first' || cohort.size !== null)
  const base = usable.reduce((sum, cohort) => sum + (data.basis === 'first' ? cohort.practiced : cohort.size ?? 0), 0)
  const count = usable.reduce((sum, cohort) => sum + (cohort.cells[1]?.count ?? 0), 0)
  return { count, base, pct: pct(count, base) }
}

/* ───────────── 11. 리텐션 — 가입한 날·주의 사람들이 며칠·몇 주 뒤에도 들어왔나 (접속일, SOMA-667) ───────────── */

/**
 * 원장: 운영 API ops-core 의 signup_rows[].active_days — 그 사람이 서비스에 들어온 한국 날짜 목록(V41
 * user_active_days, 토큰을 받거나 갱신한 날). 가입하는 순간 토큰을 받으므로 "첫 접속일 = 가입일"이다. 그래서
 * 코호트는 가입한 날·주 하나로 묶는다. 팀은 서버가 이미 뺐다(signup_rows).
 *
 * 기록은 V41 운영 배포(2026-10-12) 때 남아 있던 토큰으로 거슬러 채워졌다. 갱신으로 소진된 토큰은 폐기 30일 뒤
 * 지워지므로 빠짐없는 날은 9/13부터다(그 전 날은 갱신 없이 만료된 토큰만 남아 일부만 있다). 그래서 기록 시작(since)을
 * 그날로 못박고, 시작이 그 앞인 코호트는 보이지 않는다. dev 처럼 기록이 더 늦게 시작하면 가장 이른 날 다음 날을 쓴다.
 *
 * 접속일이 하나도 없는 가입은 뺀다 — 탈퇴(게스트 파기 포함)하면 접속일을 지우므로, 남기면 분모에만 들어간다.
 */
export const ACTIVE_DAYS_COMPLETE_SINCE = '2026-09-13'
export type RetentionUnit = 'week' | 'day'
export function parseRetentionUnit(params: URLSearchParams): RetentionUnit {
  return params.get('c_unit') === 'day' ? 'day' : 'week'
}
/**
 * 무엇을 했으면 "다시 왔다"로 보나(c_by).
 * - visit: 앱·웹에 들어옴(접속일). 코호트 = 가입한 날·주. 기록은 9/13부터.
 * - coaching·reading: 그 기능을 씀(activity_rows — 코칭은 연습 세션을 만든 날, 리딩은 회차를 시작한 날).
 * - total(종합 사용): 코칭·리딩·챌린지 업로드(challenge_entries를 만든 날, 지운 참여작 제외) 중 하나라도 함.
 *   코호트 = 그 기능(종합은 셋 중 아무거나)을 처음 쓴 날·주. 원장이 처음부터 있어 기록 시작 제한이 없다. 팀은 서버가 이미 뺐다.
 */
export type RetentionBy = 'visit' | 'coaching' | 'reading' | 'total'
const RETENTION_FEATURES: Record<Exclude<RetentionBy, 'visit'>, string[]> = {
  coaching: ['coaching'],
  reading: ['reading'],
  total: ['coaching', 'reading', 'challenge'],
}
export function parseRetentionBy(params: URLSearchParams): RetentionBy {
  const value = params.get('c_by')
  return value === 'coaching' || value === 'reading' || value === 'total' ? value : 'visit'
}

export function deriveRetention(snapshot: SnapshotLike, unit: RetentionUnit = 'week', dayCount = 28, promptChanges: PromptChange[] = [], by: RetentionBy = 'visit') {
  const core = ok(snapshot, 'core')
  const clock = coreClock(snapshot)
  const today = clock.asOfDay
  const step = unit === 'week' ? 7 : 1
  const bucketOf = (day: string) => (unit === 'week' ? mondayOf(day) : day)
  const current = bucketOf(today)
  const isDay = (day: unknown): day is string => typeof day === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(day) && day <= today

  // anchor = 코호트를 묶는 날(가입일 또는 그 기능을 처음 쓴 날)
  type Member = { signup: string; days: Set<string>; buckets: Set<string>; last: string | null }
  const members: Member[] = []
  const push = (anchor: string, days: string[]) => {
    members.push({
      signup: anchor,
      days: new Set(days),
      buckets: new Set(days.map(bucketOf)),
      last: days.reduce((a, b) => (a > b ? a : b)),
    })
  }
  let earliest: string | null = null
  if (by === 'visit') {
    const raw: any[] | null = Array.isArray(core?.signup_rows) ? core.signup_rows : null
    if (raw === null) return { status: 'unavailable' as const, reason: '운영 API가 signup_rows를 주지 않았다(운영 DB 바로 읽기가 실패했을 수 있다)' }
    if (!raw.some((row) => row && Array.isArray(row.active_days))) {
      return { status: 'unavailable' as const, reason: '운영 API가 아직 접속일(active_days)을 주지 않는다 — 서버 배포(SOMA-667) 전이다' }
    }
    for (const row of raw) {
      if (!row || !Array.isArray(row.active_days)) continue
      const signup = kstDate(row.signup_at)
      if (!signup) continue
      const days: string[] = row.active_days.filter(isDay)
      if (days.length === 0) continue
      for (const day of days) if (!earliest || day < earliest) earliest = day
      push(signup, days)
    }
  } else {
    const raw: any[] | null = Array.isArray(core?.activity_rows) ? core.activity_rows : null
    if (raw === null) return { status: 'unavailable' as const, reason: '운영 API가 activity_rows를 주지 않았다(운영 DB 바로 읽기가 실패했을 수 있다)' }
    const features = RETENTION_FEATURES[by]
    const byActor = new Map<string, Set<string>>()
    for (const row of raw) {
      if (!row || !features.includes(row.feature) || row.is_team || typeof row.actor !== 'string') continue
      const day = kstDate(row.created_at)
      if (!isDay(day)) continue
      const set = byActor.get(row.actor) ?? new Set<string>()
      set.add(day)
      byActor.set(row.actor, set)
    }
    for (const set of byActor.values()) {
      const days = [...set].sort()
      if (!earliest || days[0] < earliest) earliest = days[0]
      push(days[0], days)
    }
  }
  if (!earliest) return { status: 'unavailable' as const, reason: by === 'visit' ? '접속 기록이 아직 한 줄도 없다' : `${by === 'coaching' ? '코칭' : by === 'reading' ? '리딩' : '코칭·리딩·챌린지 업로드'} 기록이 아직 한 줄도 없다` }

  const since = by !== 'visit'
    ? earliest
    : addDays(earliest, 1) > ACTIVE_DAYS_COMPLETE_SINCE ? addDays(earliest, 1) : ACTIVE_DAYS_COMPLETE_SINCE
  let first = bucketOf(since)
  // 접속일은 9/13 전 날이 일부만 있어 그 날이 섞인 주를 뺀다. 코칭·리딩·챌린지 원장은 처음부터 있어 그대로 둔다.
  if (by === 'visit' && first < since) first = addDays(first, step)
  if (unit === 'day') {
    const windowStart = addDays(current, -(dayCount - 1))
    if (first < windowStart) first = windowStart
  }

  const byBucket = new Map<string, Member[]>()
  for (const member of members) {
    const bucket = bucketOf(member.signup)
    byBucket.set(bucket, [...(byBucket.get(bucket) ?? []), member])
  }
  const weekAgo = addDays(today, -6)
  const cohorts = []
  for (let bucket = first; bucket <= current; bucket = addDays(bucket, step)) {
    const list = byBucket.get(bucket) ?? []
    const span = Math.round(daysBetween(bucket, current) / step)
    const cells = Array.from({ length: span + 1 }, (_, k) => {
      const target = addDays(bucket, step * k)
      const count = list.filter((member) => member.buckets.has(target)).length
      return { count, pct: list.length ? pct(count, list.length) : null, partial: target === current }
    })
    const now = list.filter((member) => member.last !== null && member.last >= weekAgo).length
    const returned = list.filter((member) => [...member.days].some((day) => day > member.signup)).length
    cohorts.push({
      start: bucket,
      label: unit === 'week' ? `${md(bucket)}~${md(addDays(bucket, 6))}` : `${md(bucket)} ${WEEKDAY[new Date(`${bucket}T00:00:00Z`).getUTCDay()]}`,
      size: list.length,
      cells,
      now,
      nowPct: list.length ? pct(now, list.length) : null,
      returned,
      returnedPct: list.length ? pct(returned, list.length) : null,
      prompts: promptChanges.filter((change) => change.date >= bucket && change.date <= addDays(bucket, step - 1)),
      current: bucket === current,
    })
  }
  const maxSpan = Math.max(0, ...cohorts.map((cohort) => cohort.cells.length - 1))
  // 다음 칸(+1)이 끝난 코호트만, 인원 가중.
  const settled = cohorts.filter((cohort) => cohort.cells.length > 2 || (cohort.cells.length === 2 && !cohort.cells[1].partial))
  const nextBase = settled.reduce((sum, cohort) => sum + cohort.size, 0)
  const nextCount = settled.reduce((sum, cohort) => sum + (cohort.cells[1]?.count ?? 0), 0)
  const size = cohorts.reduce((sum, cohort) => sum + cohort.size, 0)
  return {
    status: 'ready' as const,
    unit,
    by,
    since,
    current,
    maxSpan,
    cohorts,
    next: { count: nextCount, base: nextBase, pct: pct(nextCount, nextBase) },
    totals: {
      size,
      now: cohorts.reduce((sum, cohort) => sum + cohort.now, 0),
      returned: cohorts.reduce((sum, cohort) => sum + cohort.returned, 0),
    },
  }
}

/* ───────────── 10. 개요 위쪽 · 일 / 주 / 달로 묶기 ───────────── */

export type Unit = 'day' | 'week' | 'month'
export const UNIT_LABEL: Record<Unit, string> = { day: '일', week: '주', month: '달' }

/** 개요 ?unit= 값. 기본은 일. */
export function parseUnit(params: URLSearchParams, fallback: Unit = 'day'): Unit {
  const value = params.get('unit')
  return value === 'day' || value === 'week' || value === 'month' ? value : fallback
}

const monthStart = (day: string) => `${day.slice(0, 7)}-01`
/** 매달 1일에만 쓴다 — 말일 넘침이 없다. */
function addMonths(first: string, months: number): string {
  const date = new Date(`${first}T00:00:00Z`)
  date.setUTCMonth(date.getUTCMonth() + months)
  return date.toISOString().slice(0, 10)
}
const monthEnd = (day: string) => addDays(addMonths(monthStart(day), 1), -1)
const monthsApart = (from: string, to: string) =>
  (Number(to.slice(0, 4)) - Number(from.slice(0, 4))) * 12 + Number(to.slice(5, 7)) - Number(from.slice(5, 7))

export type Period = { from: string; to: string; label: string; partial: boolean }

/** basisDay 로 끝나는 칸들(오래된 것부터). 모두 KST 날짜 단위라 칸끼리 겹치지 않는다. */
export function periodsFor(basisDay: string, unit: Unit, count: number): Period[] {
  const out: Period[] = []
  for (let i = count - 1; i >= 0; i--) {
    if (unit === 'day') {
      const day = addDays(basisDay, -i)
      out.push({ from: day, to: day, label: md(day), partial: false })
    } else if (unit === 'week') {
      const to = addDays(basisDay, -7 * i)
      const from = addDays(to, -6)
      out.push({ from, to, label: md(from), partial: false })
    } else {
      const from = addMonths(monthStart(basisDay), -i)
      const full = monthEnd(from)
      const to = i === 0 ? basisDay : full
      out.push({ from, to, label: `${Number(from.slice(5, 7))}월`, partial: to !== full })
    }
  }
  return out
}

function statsBetween(rows: SessionRow[], daily: Map<string, any>, dailyFirst: string | null, from: string, to: string) {
  const actors = actorsBetween(rows, from, to)
  const sessions = [...actors.values()].reduce((sum, count) => sum + count, 0)
  // daily_active 는 42일만 온다 — 그보다 앞선 칸의 가입은 모른다(0 이 아니라 null).
  let signups: number | null = null
  let signupsApp: number | null = null
  if (dailyFirst !== null && dailyFirst <= from) {
    signups = 0
    signupsApp = 0
    for (let day = from; day <= to; day = addDays(day, 1)) {
      signups += num(daily.get(day)?.signups_real) ?? 0
      signupsApp += num(daily.get(day)?.signups_app_real) ?? 0
    }
  }
  return {
    practiced: actors.size,
    repeat: [...actors.values()].filter((count) => count >= 2).length,
    sessions,
    perActor: actors.size ? Math.round((sessions / actors.size) * 10) / 10 : null,
    signups,
    signupsApp,
    signupsWeb: signups !== null && signupsApp !== null ? Math.max(0, signups - signupsApp) : null,
  }
}

/**
 * 개요 KPI · 추이 — 일(30일) / 주(10주) / 달(최대 6개월).
 * 마지막 칸이 KPI 값이고, 비교 값은 바로 앞 칸이다. 달은 이번 달이 덜 찼으니 지난달 같은 날수와 비교한다.
 */
export function deriveTrend(snapshot: SnapshotLike, unit: Unit) {
  const clock = coreClock(snapshot)
  const rows = realSessions(snapshot)
  const core = ok(snapshot, 'core')
  const dailyList: any[] = Array.isArray(core?.daily_active) ? core.daily_active.filter((row: any) => typeof row?.date === 'string') : []
  const daily = new Map<string, any>(dailyList.map((row) => [row.date, row]))
  const dailyFirst = dailyList.length ? dailyList.map((row) => row.date as string).sort()[0] : null
  const basis = clock.basisDay

  let count = unit === 'day' ? 30 : unit === 'week' ? 10 : 6
  if (unit === 'month') {
    const earliest = rows.map((row) => kstDate(row.created_at)).filter((day): day is string => !!day).sort()[0]
    if (earliest) count = Math.max(1, Math.min(6, monthsApart(monthStart(earliest), monthStart(basis)) + 1))
  }
  const periods = periodsFor(basis, unit, count).map((period) => ({ ...period, ...statsBetween(rows, daily, dailyFirst, period.from, period.to) }))
  const current = periods[periods.length - 1]

  let prevFrom: string
  let prevTo: string
  if (unit === 'day') {
    prevFrom = prevTo = addDays(current.from, -1)
  } else if (unit === 'week') {
    prevFrom = addDays(current.from, -7)
    prevTo = addDays(current.to, -7)
  } else {
    prevFrom = addMonths(current.from, -1)
    const sameLength = addDays(prevFrom, daysBetween(current.from, current.to))
    const end = monthEnd(prevFrom)
    prevTo = sameLength < end ? sameLength : end
  }
  const previous = { from: prevFrom, to: prevTo, ...statsBetween(rows, daily, dailyFirst, prevFrom, prevTo) }

  const range = (from: string, to: string) => (from === to ? md(from) : `${md(from)}~${md(to)}`)
  // now/prev 는 설명 줄, short 는 KPI 칸 아래 작은 글씨.
  const words =
    unit === 'day'
      ? { now: `${md(current.from)} 하루`, prev: `그 전날(${md(prevFrom)})`, nowShort: md(current.from), prevShort: '그 전날', span: `최근 ${periods.length}일` }
      : unit === 'week'
        ? { now: `최근 7일(${range(current.from, current.to)})`, prev: `그 전 7일(${range(prevFrom, prevTo)})`, nowShort: '최근 7일', prevShort: '지난주', span: `최근 ${periods.length}주` }
        : {
            now: `이번 달(${range(current.from, current.to)})`,
            prev: current.partial ? `지난달 같은 기간(${range(prevFrom, prevTo)})` : '지난달',
            nowShort: current.partial ? `이번 달 ${Number(current.to.slice(8, 10))}일까지` : '이번 달',
            prevShort: current.partial ? '지난달 같은 기간' : '지난달',
            span: `최근 ${periods.length}개월`,
          }
  // KPI는 최근 구간을 유지하고, 그래프 탐색용 전체 기간은 별도로 제공한다.
  const earliest = [...rows.map((row) => kstDate(row.created_at)), dailyFirst]
    .filter((day): day is string => !!day && day <= basis).sort()[0]
  const historyCount = earliest
    ? Math.max(count, unit === 'month' ? monthsApart(monthStart(earliest), monthStart(basis)) + 1
      : Math.floor(daysBetween(earliest, basis) / (unit === 'week' ? 7 : 1)) + 1)
    : count
  const history = periodsFor(basis, unit, historyCount).map((period) => ({ ...period, ...statsBetween(rows, daily, dailyFirst, period.from, period.to) }))
  return { unit, periods, history, current, previous, words, signupsSince: dailyFirst }
}

/* ───────────── 11. 기능별 사용 (SOMA-570) ───────────── */

const n0 = (value: unknown): number => (typeof value === 'number' && Number.isFinite(value) ? value : 0)
const isNum = (value: unknown): value is number => typeof value === 'number' && Number.isFinite(value)

/** 비공개 참여작 수. `private` 가 있으면 그대로, 없으면 `total - public`, 그것도 못 구하면 null. */
export function privateEntryCount(entries: any): number | null {
  if (!entries || typeof entries !== 'object') return null
  if (isNum(entries.private)) return entries.private
  if (isNum(entries.total) && isNum(entries.public)) return Math.max(0, entries.total - entries.public)
  return null
}

export interface ChallengeEntryRow {
  entryId: string
  challengeId: string
  challengeOrigin: string
  actor: string
  visibility: 'public' | 'private' | string
  status: string
  hasVideo: boolean
  createdAt: string
  publishedAt: string | null
  views: number
  likes: number
  comments: number
  aiReport: string | null
}

/**
 * 운영 API 의 `features.challenges.recent_entries` 를 화면 행으로 바꾼다.
 * 배열이 아니면(배포 전 · 백업 폴백) null 을 돌려 "아직 안 옴"과 "0건"을 구분한다.
 */
export function recentChallengeEntries(list: unknown): ChallengeEntryRow[] | null {
  if (!Array.isArray(list)) return null
  return list
    .filter((row) => row && typeof row === 'object')
    .map((row: any) => ({
      entryId: String(row.entry_id ?? ''),
      challengeId: String(row.challenge_id ?? ''),
      challengeOrigin: String(row.challenge_origin ?? ''),
      actor: String(row.actor ?? ''),
      visibility: String(row.visibility ?? ''),
      status: String(row.status ?? ''),
      hasVideo: row.has_video === true,
      createdAt: String(row.created_at ?? ''),
      publishedAt: typeof row.published_at === 'string' ? row.published_at : null,
      views: n0(row.views),
      likes: n0(row.likes),
      comments: n0(row.comments),
      aiReport: typeof row.ai_report === 'string' ? row.ai_report : null,
    }))
}

/**
 * 운영 API ops-core 의 `features` 를 화면 모델로 바꾼다. 전부 팀 제외 값이다.
 * 운영 API 가 아직 이 묶음을 주지 않으면(배포 전 · 백업 폴백) null.
 */
export function deriveFeatures(snapshot: SnapshotLike, days = 30) {
  const core = ok(snapshot, 'core')
  const f = core?.features
  if (!f || typeof f !== 'object') return null
  const tail = (list: any) => (Array.isArray(list) ? list.slice(-days) : [])
  const reading = f.reading ?? {}
  const challenges = f.challenges ?? {}
  const feedback = f.feedback ?? {}
  const rs = reading.sessions ?? {}
  const finished = n0(rs.completed) + n0(rs.stopped)
  const rec = reading.recordings ?? {}
  const judged = n0(rec.matched) + n0(rec.unmatched)
  const ratings = feedback.ratings ?? {}
  const rated = n0(ratings.helpful) + n0(ratings.not_helpful)
  const survey = feedback.exit_survey ?? {}
  const entries = challenges.entries ?? {}
  return {
    reading: {
      scripts: reading.scripts ?? {},
      sessions: rs,
      recordings: rec,
      memorization: reading.memorization ?? {},
      completionRate: pct(n0(rs.completed), finished),
      quizShare: pct(n0(rs.quiz), n0(rs.total)),
      recordShare: pct(n0(rs.recorded), n0(rs.total)),
      matchRate: pct(n0(rec.matched), judged),
      daily: tail(reading.daily),
    },
    challenges: {
      challenges: challenges.challenges ?? {},
      entries,
      // 비공개 참여작 수(SOMA-578). 운영 API 가 private 를 직접 주면 그 값, 아니면 total - public 로 되살린다.
      // 둘 다 없으면 null — 0 으로 읽으면 "비공개 없음"으로 오해한다.
      privateEntries: privateEntryCount(entries),
      // 참여작별 목록(SOMA-578). 운영 API 가 아직 안 주면 null(빈 배열과 구분한다 — 배포 전인지 정말 0건인지).
      recentEntries: recentChallengeEntries(challenges.recent_entries),
      likes: challenges.likes ?? {},
      comments: challenges.comments ?? {},
      saves: challenges.saves ?? {},
      views: challenges.views ?? {},
      reports: challenges.reports ?? {},
      aiReports: challenges.ai_reports ?? {},
      daily: tail(challenges.daily),
    },
    feedback: {
      notes: feedback.notes ?? {},
      ratings,
      helpfulRate: pct(n0(ratings.helpful), rated),
      rated,
      survey,
      answeredRate: pct(n0(survey.answered), n0(survey.total)),
      daily: tail(feedback.daily),
    },
    community: f.community ?? {},
    accounts: f.accounts ?? {},
  }
}

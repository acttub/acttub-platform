/** 코호트: 들어온 주별로 몇 명이 남았나. 리텐션: 가입한 날·주의 사람들이 며칠·몇 주 뒤에도 들어왔나 (접속일, SOMA-667). */
import { addDays, DAY, daysBetween, kstDate, md } from './days'
import { coreClock, dataOf, num, pct, realSessions, type SnapshotLike } from './snapshot'

export type CohortBasis = 'first' | 'signup'
export type CohortUnit = 'week' | 'day'
export type PromptChange = { date: string; sha: string; title: string; pr: number | null }

/** KST 날짜가 속한 주의 월요일. */
export function mondayOf(day: string): string {
  const date = new Date(`${day}T00:00:00Z`)
  const weekday = (date.getUTCDay() + 6) % 7 // 월=0 … 일=6
  return addDays(day, -weekday)
}

const WEEKDAY = ['일', '월', '화', '수', '목', '금', '토']

/**
 * unit=week: 월~일 주 단위, 전체 기간.
 * unit=day: KST 하루 단위, 최근 dayCount 일의 코호트만(표가 너무 넓어지지 않게). 칸은 그날 · +1일 · +2일 …
 * 변수 이름의 week 는 "한 칸(주 또는 일)"을 뜻한다.
 */
export function deriveCohorts(snapshot: SnapshotLike, basis: CohortBasis, promptChanges: PromptChange[] = [], unit: CohortUnit = 'week', dayCount = 28) {
  const clock = coreClock(snapshot)
  const core = dataOf(snapshot, 'core')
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

  const byCohort = Map.groupBy(actors.values(), (actor) => bucketOf(basis === 'first' ? actor.first : actor.signup ?? actor.first))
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
  const core = dataOf(snapshot, 'core')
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

  const byBucket = Map.groupBy(members, (member) => bucketOf(member.signup))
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

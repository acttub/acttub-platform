/** 추이: 주간(6주) · 일별(42일) · 개요의 일/주/달. */
import { addDays, DAY, daysBetween, kstDate, md } from './days'
import { coreClock, dataOf, num, pct, realSessions, type SessionRow, type SnapshotLike } from './snapshot'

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

type DayActors = Map<string, Map<string, number>>

/** KST 날짜 → 그날 세션을 만든 배우별 세션 수. 기간마다 전체 행을 다시 훑지 않게 한 번만 만든다. */
function actorsByDay(rows: SessionRow[]): DayActors {
  const days: DayActors = new Map()
  for (const row of rows) {
    const day = kstDate(row.created_at)
    if (!day) continue
    const counts = days.get(day) ?? new Map<string, number>()
    counts.set(row.actor, (counts.get(row.actor) ?? 0) + 1)
    days.set(day, counts)
  }
  return days
}

/** fromDay~toDay(양 끝 포함) 배우별 세션 수. */
function actorsBetween(days: DayActors, fromDay: string, toDay: string) {
  const counts = new Map<string, number>()
  for (let day = fromDay; day <= toDay; day = addDays(day, 1)) {
    for (const [actor, count] of days.get(day) ?? []) counts.set(actor, (counts.get(actor) ?? 0) + count)
  }
  return counts
}

export function deriveWeekly(snapshot: SnapshotLike, weeks = 6) {
  const clock = coreClock(snapshot)
  const core = dataOf(snapshot, 'core')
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
  const core = dataOf(snapshot, 'core')
  const app = dataOf(snapshot, 'app')
  const edge = dataOf(snapshot, 'edge')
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

function statsBetween(days: DayActors, daily: Map<string, any>, dailyFirst: string | null, from: string, to: string) {
  const actors = actorsBetween(days, from, to)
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
  const days = actorsByDay(realSessions(snapshot))
  const firstSessionDay = [...days.keys()].sort()[0]
  const core = dataOf(snapshot, 'core')
  const dailyList: any[] = Array.isArray(core?.daily_active) ? core.daily_active.filter((row: any) => typeof row?.date === 'string') : []
  const daily = new Map<string, any>(dailyList.map((row) => [row.date, row]))
  const dailyFirst = dailyList.length ? dailyList.map((row) => row.date as string).sort()[0] : null
  const basis = clock.basisDay

  let count = unit === 'day' ? 30 : unit === 'week' ? 10 : 6
  if (unit === 'month') {
    if (firstSessionDay) count = Math.max(1, Math.min(6, monthsApart(monthStart(firstSessionDay), monthStart(basis)) + 1))
  }
  const periods = periodsFor(basis, unit, count).map((period) => ({ ...period, ...statsBetween(days, daily, dailyFirst, period.from, period.to) }))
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
  const previous = { from: prevFrom, to: prevTo, ...statsBetween(days, daily, dailyFirst, prevFrom, prevTo) }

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
  const earliest = [firstSessionDay, dailyFirst].filter((day): day is string => !!day && day <= basis).sort()[0]
  const historyCount = earliest
    ? Math.max(count, unit === 'month' ? monthsApart(monthStart(earliest), monthStart(basis)) + 1
      : Math.floor(daysBetween(earliest, basis) / (unit === 'week' ? 7 : 1)) + 1)
    : count
  const history = periodsFor(basis, unit, historyCount).map((period) => ({ ...period, ...statsBetween(days, daily, dailyFirst, period.from, period.to) }))
  return { unit, periods, history, current, previous, words, signupsSince: dailyFirst }
}

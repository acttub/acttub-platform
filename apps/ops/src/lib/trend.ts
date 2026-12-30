/** 추이: 주간 · 일별 · 개요의 일/주/달. */
import { addDays, addMonths, DAY, daysBetween, kstDate, md } from './days'
import { pick } from './format'
import { list, sum } from './rows'
import { coreClock, dataOf, num, pct, realSessions, type SessionRow, type SnapshotLike } from './snapshot'

const tenth = (value: number) => Math.round(value * 10) / 10

/** 날짜별 가입(팀 제외). 서버는 오늘까지 42일만 준다. */
export function signupsOf(snapshot: SnapshotLike) {
  const rows = list(dataOf(snapshot, 'core')?.daily_active)
  const since: string | null = rows.map((row) => row.date).sort()[0] ?? null
  const between = (from: string, to: string) => {
    const own = rows.filter((row) => row.date >= from && row.date <= to)
    const [signups, signupsApp] = ['signups_real', 'signups_app_real'].map((key) => sum(own.map((row) => num(row[key]) ?? 0)))
    return { signups, signupsApp, signupsWeb: Math.max(0, signups - signupsApp) }
  }
  /** 42일보다 앞선 날이 낀 칸의 가입은 0 이 아니라 모르는 값(null)이다. */
  const known = (from: string, to: string) =>
    since !== null && since <= from ? between(from, to) : { signups: null, signupsApp: null, signupsWeb: null }
  return { since, between, known }
}

/** 코칭 세션을 칸에 나눠 담는다(오래된 칸부터). 주는 기준 시각에서 7일씩 거슬러, 일은 기준 시각 전날까지 KST 하루씩이다. */
export function sessionCells(snapshot: SnapshotLike, unit: 'week' | 'day', count: number) {
  const { asOfMs, basisDay } = coreClock(snapshot)
  const size = unit === 'week' ? 7 : 1
  const first = unit === 'week' ? kstDate(asOfMs - 7 * count * DAY)! : addDays(basisDay, 1 - count)
  const cellOf = (row: SessionRow) =>
    unit === 'week'
      ? count - 1 - Math.floor((asOfMs - Date.parse(row.created_at)) / (7 * DAY))
      : daysBetween(first, kstDate(row.created_at)!)
  const rows = Map.groupBy(realSessions(snapshot), cellOf)
  const firstCell = new Map<string, number>()
  for (const [cell, own] of rows) for (const { actor } of own) firstCell.set(actor, Math.min(cell, firstCell.get(actor) ?? cell))
  return Array.from({ length: count }, (_, index) => {
    const from = addDays(first, size * index)
    return { from, to: addDays(from, size - 1), rows: rows.get(index) ?? [], isNew: (actor: string) => firstCell.get(actor) === index }
  })
}

type Use = Pick<SessionRow, 'actor' | 'created_at'>
const usageOf = (rows: Use[]) => {
  const actors = Map.groupBy(rows, (row) => row.actor)
  return { practiced: actors.size, repeat: [...actors.values()].filter((own) => own.length > 1).length, sessions: rows.length }
}

/** 칸마다 이용한 배우, 두 번 넘게 이용한 배우, 전에도 이용한 적 있는 배우. */
const usageByCell = (snapshot: SnapshotLike, unit: 'week' | 'day', count: number) =>
  sessionCells(snapshot, unit, count).map(({ from, to, rows, isNew }) => {
    const returning = [...new Set(rows.map((row) => row.actor))].filter((actor) => !isNew(actor)).length
    return { from, to, rows, ...usageOf(rows), returning }
  })

export function deriveWeekly(snapshot: SnapshotLike, weeks: number) {
  const signups = signupsOf(snapshot)
  return usageByCell(snapshot, 'week', weeks).map(({ rows, ...week }) => {
    const talks = rows.filter((row) => row.coach_session_id)
    const closed = talks.filter((row) => row.coach_status === 'closed').length
    const stuck = talks.filter((row) => row.coach_status === 'open').length
    const turns = talks.map((row) => num(row.turns_actor)).filter((value) => value !== null)
    return {
      ...week,
      ...signups.known(week.from, week.to),
      closed,
      stuck,
      other: rows.length - closed - stuck,
      closeRate: pct(closed, talks.length),
      avgTurns: turns.length ? tenth(sum(turns) / turns.length) : null,
    }
  })
}

export function deriveDaily(snapshot: SnapshotLike, days: number) {
  const byDate = (rows: unknown) => new Map(list(rows).map((row) => [row.date, row]))
  const signedUp = byDate(dataOf(snapshot, 'core')?.daily_active)
  const app = byDate(dataOf(snapshot, 'app')?.active?.days)
  const edge = byDate(dataOf(snapshot, 'edge')?.days)
  return usageByCell(snapshot, 'day', days).map(({ rows, from: date, to, ...day }) => {
    const [signups, signupsApp] = ['signups_real', 'signups_app_real'].map((key) => num(signedUp.get(date)?.[key]))
    return {
      date,
      ...day,
      signups,
      signupsApp,
      signupsWeb: signups === null || signupsApp === null ? null : Math.max(0, signups - signupsApp),
      appActive: num(app.get(date)?.users),
      webDevices: num(edge.get(date)?.devices),
      downloads: num(edge.get(date)?.downloads),
    }
  })
}

export type Unit = 'day' | 'week' | 'month'
export const UNIT_LABEL: Record<Unit, string> = { day: '일', week: '주', month: '달' }

/** 개요 ?unit= 값. 기본은 일. */
export const parseUnit = (params: URLSearchParams): Unit => pick(params, 'unit', UNIT_LABEL, 'day')

export type Period = { from: string; to: string; label: string; partial: boolean }

/** basisDay 로 끝나는 칸들(오래된 것부터). 모두 KST 날짜 단위라 칸끼리 겹치지 않는다. */
export function periodsFor(basisDay: string, unit: Unit, count: number): Period[] {
  return Array.from({ length: count }, (_, index) => {
    const ago = count - 1 - index
    if (unit === 'month') {
      const from = addMonths(basisDay, -ago)
      const full = addDays(addMonths(from, 1), -1)
      const to = ago ? full : basisDay
      return { from, to, label: `${Number(from.slice(5, 7))}월`, partial: to !== full }
    }
    const size = unit === 'week' ? 7 : 1
    const to = addDays(basisDay, -size * ago)
    const from = addDays(to, 1 - size)
    return { from, to, label: md(from), partial: false }
  })
}

/** 그날부터 기준일까지 몇 칸인가. */
function cellsSince(day: string, basisDay: string, unit: Unit): number {
  if (unit !== 'month') return Math.floor(daysBetween(day, basisDay) / (unit === 'week' ? 7 : 1)) + 1
  const [from, to] = [day, basisDay].map((date) => Number(date.slice(0, 4)) * 12 + Number(date.slice(5, 7)))
  return to - from + 1
}

/**
 * 개요 KPI · 추이 — 일(30일) / 주(10주) / 달(최대 6개월). 그래프에서 거슬러 볼 전체 기간은 `history` 다.
 * 마지막 칸이 KPI 값이고, 비교 값은 바로 앞 칸이다. 달은 이번 달이 덜 찼으니 지난달 같은 날수와 비교한다.
 * `uses` 가 null 이면 이용 기록을 못 받은 것이다. 칸(날짜)과 가입만 남기고 이용 숫자는 모르는 값으로 둔다.
 */
export function deriveTrend(snapshot: SnapshotLike, unit: Unit, uses: Use[] | null = realSessions(snapshot)) {
  const basis = coreClock(snapshot).basisDay
  const signups = signupsOf(snapshot)
  const days = [...Map.groupBy(uses ?? realSessions(snapshot), (row) => kstDate(row.created_at)!)]
  const statsOf = <T extends { from: string; to: string }>(span: T) => {
    const used = usageOf(days.flatMap(([day, rows]) => (day >= span.from && day <= span.to ? rows : [])))
    const usage = uses ? used : { practiced: null, repeat: null, sessions: null }
    const perActor = used.practiced && uses ? tenth(used.sessions / used.practiced) : null
    return { ...span, ...usage, perActor, ...signups.known(span.from, span.to) }
  }

  const firstDay = days.map(([day]) => day).sort()[0]
  const earliest = [firstDay, signups.since].filter((day) => day && day <= basis).sort()[0]
  const count = unit === 'day' ? 30 : unit === 'week' ? 10 : firstDay ? Math.max(1, Math.min(6, cellsSince(firstDay, basis, unit))) : 6
  const history = periodsFor(basis, unit, Math.max(count, earliest ? cellsSince(earliest, basis, unit) : 0)).map(statsOf)
  const periods = history.slice(-count)
  const current = history.at(-1)!

  const from = unit === 'month' ? addMonths(current.from, -1) : addDays(current.from, unit === 'week' ? -7 : -1)
  const sameLength = addDays(from, daysBetween(current.from, current.to))
  const lastDay = addDays(current.from, -1)
  const previous = statsOf({ from, to: sameLength < lastDay ? sameLength : lastDay })

  const range = (span: { from: string; to: string }) => (span.from === span.to ? md(span.from) : `${md(span.from)}~${md(span.to)}`)
  const [now, before] = [range(current), range(previous)]
  // now/prev 는 설명 줄, nowShort/prevShort 는 KPI 칸 아래 작은 글씨.
  const words = {
    day: { now: `${now} 하루`, prev: `그 전날(${before})`, nowShort: now, prevShort: '그 전날' },
    week: { now: `최근 7일(${now})`, prev: `그 전 7일(${before})`, nowShort: '최근 7일', prevShort: '지난주' },
    month: current.partial
      ? { now: `이번 달(${now})`, prev: `지난달 같은 기간(${before})`, nowShort: `이번 달 ${Number(current.to.slice(8))}일까지`, prevShort: '지난달 같은 기간' }
      : { now: `이번 달(${now})`, prev: '지난달', nowShort: '이번 달', prevShort: '지난달' },
  }[unit]
  return { periods, history, current, previous, words, signupsSince: signups.since }
}

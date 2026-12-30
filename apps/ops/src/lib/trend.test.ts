import { describe, expect, it } from 'vitest'
import { row, snapshot } from '../test/snapshot'
import { deriveDaily, deriveTrend, deriveWeekly, parseUnit, periodsFor } from './trend'

describe('deriveWeekly 마지막 주', () => {
  it('as_of 앞 7일을 세고, as_of 뒤와 그 전 주는 뺀다', () => {
    const weekly = deriveWeekly(
      snapshot([
        row({ actor: 'a', created_at: '2026-09-23T10:00:00+00:00' }),
        row({ actor: 'a', created_at: '2026-09-22T10:00:00+00:00' }),
        row({ actor: 'b', created_at: '2026-09-20T10:00:00+00:00' }),
        row({ actor: 'c', created_at: '2026-09-12T10:00:00+00:00' }),
        row({ actor: 'z', created_at: '2026-09-23T19:30:00+00:00' }), // as_of 뒤 — 빼야 한다
      ]),
      2
    )
    expect(weekly.map(({ practiced, repeat, sessions }) => ({ practiced, repeat, sessions }))).toEqual([
      { practiced: 1, repeat: 0, sessions: 1 },
      { practiced: 2, repeat: 1, sessions: 3 },
    ])
  })
})

describe('charts', () => {
  const rows = [
    row({ actor: 'a', created_at: '2026-09-23T03:00:00+00:00', coach_status: 'closed' }),
    row({ actor: 'a', created_at: '2026-09-22T03:00:00+00:00', coach_status: 'open' }),
    row({ actor: 'b', created_at: '2026-09-10T03:00:00+00:00' }),
  ]
  it('주간은 as_of 에서 7일씩 끊고 결과를 나눈다', () => {
    const weekly = deriveWeekly(snapshot(rows), 3)
    expect(weekly.map((week) => week.practiced)).toEqual([0, 1, 1])
    expect(weekly[2]).toMatchObject({ repeat: 1, closed: 1, stuck: 1, closeRate: 50 })
  })
  it('가입 데이터가 없는 주는 0이 아니라 null', () => {
    expect(deriveWeekly(snapshot(rows), 2)[0].signups).toBe(null)
  })
  it('일별은 as_of 전날까지, 날짜마다 연습한 배우를 센다', () => {
    const daily = deriveDaily(snapshot(rows), 3)
    expect(daily.map((day) => day.date)).toEqual(['2026-09-21', '2026-09-22', '2026-09-23'])
    expect(daily.map((day) => day.practiced)).toEqual([0, 1, 1])
  })
  it('일별 표에서 가입을 못 받은 날은 0이 아니라 null', () => {
    const daily_active = [{ date: '2026-09-22', signups_real: null, signups_app_real: 2 }, { date: '2026-09-23', signups_real: 5, signups_app_real: 2 }]
    const daily = deriveDaily(snapshot(rows, { core: { daily_active } }), 3)
    expect(daily.map(({ signups, signupsWeb }) => [signups, signupsWeb])).toEqual([[null, null], [null, null], [5, 3]])
  })
  it('일별 재방문은 그날 전에도 연습한 배우, 2번 이상은 그날 세션 2개 이상', () => {
    const more = [
      ...rows,
      row({ actor: 'c', created_at: '2026-09-23T05:00:00+00:00' }),
      row({ actor: 'c', created_at: '2026-09-23T06:00:00+00:00' }),
    ]
    const daily = deriveDaily(snapshot(more), 3)
    expect(daily.map((day) => day.practiced)).toEqual([0, 1, 2])
    expect(daily.map((day) => day.returning)).toEqual([0, 0, 1])
    expect(daily.map((day) => day.repeat)).toEqual([0, 0, 1])
  })
})

describe('개요 일 / 주 / 달 묶기', () => {
  const at = (day: string, hour = 12) => new Date(`${day}T${String(hour).padStart(2, '0')}:00:00+09:00`).toISOString()
  const daily = (days: Array<[string, number, number]>) => days.map(([date, signups, app]) => ({ date, signups_real: signups, signups_app_real: app }))

  it('주소 값이 없거나 이상하면 일 단위', () => {
    expect(parseUnit(new URLSearchParams(''))).toBe('day')
    expect(parseUnit(new URLSearchParams('unit=year'))).toBe('day')
    expect(parseUnit(new URLSearchParams('unit=week'))).toBe('week')
    expect(parseUnit(new URLSearchParams('unit=month'))).toBe('month')
  })

  it('칸은 겹치지 않고 기준일로 끝난다 · 이번 달은 덜 찬 칸', () => {
    expect(periodsFor('2026-09-23', 'day', 3).map((p) => p.from)).toEqual(['2026-09-21', '2026-09-22', '2026-09-23'])
    const weeks = periodsFor('2026-09-23', 'week', 2)
    expect(weeks.map((p) => [p.from, p.to])).toEqual([['2026-09-10', '2026-09-16'], ['2026-09-17', '2026-09-23']])
    const months = periodsFor('2026-09-23', 'month', 3)
    expect(months.map((p) => [p.label, p.from, p.to, p.partial])).toEqual([
      ['7월', '2026-07-01', '2026-07-31', false],
      ['8월', '2026-08-01', '2026-08-31', false],
      ['9월', '2026-09-01', '2026-09-23', true],
    ])
  })

  it('일 단위는 기준일(as_of 전날) 하루를 그 전날과 비교한다', () => {
    const rows = [
      row({ actor: '배우 a', created_at: at('2026-09-23', 10) }),
      row({ actor: '배우 a', created_at: at('2026-09-23', 20) }),
      row({ actor: '배우 b', created_at: at('2026-09-22') }),
      row({ actor: '배우 c', created_at: at('2026-09-24', 2) }), // as_of 날 새벽 — 아직 안 센다
    ]
    const t = deriveTrend(snapshot(rows, { core: { daily_active: daily([['2026-09-22', 2, 1], ['2026-09-23', 5, 4]]) } }), 'day')
    expect(t.periods).toHaveLength(30)
    expect(t.current).toMatchObject({ from: '2026-09-23', practiced: 1, repeat: 1, sessions: 2, signups: 5, signupsApp: 4, signupsWeb: 1 })
    expect(t.previous).toMatchObject({ from: '2026-09-22', practiced: 1, sessions: 1, signups: 2 })
  })

  it('주 단위는 7일씩 10칸', () => {
    const rows = [row({ actor: '배우 a', created_at: at('2026-09-17') }), row({ actor: '배우 b', created_at: at('2026-09-16') })]
    const t = deriveTrend(snapshot(rows), 'week')
    expect(t.periods).toHaveLength(10)
    expect(t.current).toMatchObject({ from: '2026-09-17', to: '2026-09-23', practiced: 1 })
    expect(t.previous).toMatchObject({ from: '2026-09-10', to: '2026-09-16', practiced: 1 })
  })

  it('달 단위는 첫 데이터가 있는 달부터, 지난달은 같은 날수만큼 비교 · 가입 기록이 없는 달은 null', () => {
    const rows = [
      row({ actor: '배우 a', created_at: at('2026-08-05') }),
      row({ actor: '배우 b', created_at: at('2026-08-30') }), // 지난달 같은 기간(8/1~8/23) 밖
      row({ actor: '배우 a', created_at: at('2026-09-02') }),
    ]
    const t = deriveTrend(snapshot(rows, { core: { daily_active: daily([['2026-08-20', 1, 1], ['2026-09-02', 3, 2]]) } }), 'month')
    expect(t.periods.map((p) => p.label)).toEqual(['8월', '9월'])
    expect(t.periods.map((p) => p.practiced)).toEqual([2, 1])
    expect(t.previous).toMatchObject({ from: '2026-08-01', to: '2026-08-23', practiced: 1 })
    expect(t.periods[0].signups).toBeNull()
    expect(t.current.signups).toBe(3)
    expect(t.words.prevShort).toBe('지난달 같은 기간')
  })
})

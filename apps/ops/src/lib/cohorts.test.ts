import { describe, expect, it } from 'vitest'
import { row, snapshot } from '../test/snapshot'
import { deriveCohorts, deriveRetention, mondayOf, nextWeekReturn, parseRetentionBy } from './cohorts'

describe('cohorts', () => {
  it('주는 월요일에 시작한다(KST)', () => {
    expect(mondayOf('2026-09-24')).toBe('2026-09-21')
    expect(mondayOf('2026-09-21')).toBe('2026-09-21')
    expect(mondayOf('2026-09-20')).toBe('2026-09-14')
  })
  it('첫 연습한 주로 묶고, 이후 주차마다 다시 온 사람을 센다', () => {
    const rows = [
      row({ actor: 'a', created_at: '2026-09-08T03:00:00+00:00' }), // 9/7주
      row({ actor: 'a', created_at: '2026-09-15T03:00:00+00:00' }), // 9/14주 (+1)
      row({ actor: 'a', created_at: '2026-09-22T03:00:00+00:00' }), // 9/21주 (+2, 진행 중)
      row({ actor: 'b', created_at: '2026-09-09T03:00:00+00:00' }), // 9/7주, 안 돌아옴
    ]
    const data = deriveCohorts(snapshot(rows), 'first', [{ date: '2026-09-10', sha: 'x', title: 'p', pr: 1 }])
    const first = data.cohorts[0]
    expect(first.week).toBe('2026-09-07')
    expect(first.cells.map((cell) => cell.count)).toEqual([2, 1, 1])
    expect(first.cells.map((cell) => cell.pct)).toEqual([100, 50, 50])
    expect(first.cells[2].partial).toBe(true)
    expect(first.now).toBe(1)
    expect(first.prompts).toHaveLength(1)
    expect(data.cohorts.map((cohort) => cohort.week)).toEqual(['2026-09-07', '2026-09-14', '2026-09-21'])
  })
  it('일 단위는 첫 연습한 날로 묶고 +1일, +2일 … 그날 다시 온 사람을 센다', () => {
    const rows = [
      row({ actor: 'a', created_at: '2026-09-21T03:00:00+00:00' }), // 9/21
      row({ actor: 'a', created_at: '2026-09-22T03:00:00+00:00' }), // +1일
      row({ actor: 'b', created_at: '2026-09-21T05:00:00+00:00' }), // 9/21, 안 돌아옴
      row({ actor: 'c', created_at: '2026-09-01T03:00:00+00:00' }), // 28일 창 밖
    ]
    const data = deriveCohorts(snapshot(rows), 'first', [], 'day', 7)
    expect(data.unit).toBe('day')
    expect(data.cohorts.map((cohort) => cohort.week)).toEqual(['2026-09-18', '2026-09-19', '2026-09-20', '2026-09-21', '2026-09-22', '2026-09-23', '2026-09-24'])
    const first = data.cohorts.find((cohort) => cohort.week === '2026-09-21')!
    expect(first.label).toBe('9/21 월')
    expect(first.cells.map((cell) => cell.count)).toEqual([2, 1, 0, 0])
    expect(first.cells[3].partial).toBe(true)
    expect(data.totals.practiced).toBe(3)
    expect(nextWeekReturn(data)).toEqual({ count: 1, base: 2, pct: 50 })
  })
  it('가입 기준은 가입 수를 모르는 주의 크기를 null 로 둔다', () => {
    const data = deriveCohorts(snapshot([row({ actor: 'a', signup_at: '2026-09-01T00:00:00+00:00' })]), 'signup')
    expect(data.cohorts[0].size).toBe(null)
    expect(data.cohorts[0].practiced).toBe(1)
  })
})

describe('nextWeekReturn', () => {
  it('다음 주가 끝난 코호트만 인원 가중으로 센다', () => {
    const rows = [
      row({ actor: 'a', created_at: '2026-09-01T03:00:00+00:00' }),
      row({ actor: 'a', created_at: '2026-09-08T03:00:00+00:00' }),
      row({ actor: 'b', created_at: '2026-09-02T03:00:00+00:00' }),
      row({ actor: 'c', created_at: '2026-09-15T03:00:00+00:00' }), // 다음 주(9/21주)가 진행 중 — 빠진다
    ]
    expect(nextWeekReturn(deriveCohorts(snapshot(rows), 'first'))).toEqual({ count: 1, base: 2, pct: 50 })
  })
})

describe('리텐션(접속일)', () => {
  const signup = (day: string, days: string[]) => ({ actor: 'x', signup_at: `${day}T01:00:00.000000Z`, active_days: days })
  const rows = [
    signup('2026-09-03', ['2026-09-10']), // 가장 이른 접속일 9/10 → 기록 시작 9/11, 이 사람의 주는 안 보인다
    signup('2026-09-15', ['2026-09-15', '2026-09-22']),
    signup('2026-09-16', ['2026-09-16']),
    signup('2026-09-17', []), // 탈퇴로 접속일이 지워진 가입 — 분모에서도 뺀다
    signup('2026-09-22', ['2026-09-22', '2026-09-23']),
  ]
  it('접속일을 아직 안 주면 이유와 함께 비운다', () => {
    expect(deriveRetention(snapshot([], { core: { signup_rows: [{ actor: 'x', signup_at: '2026-09-15T01:00:00Z' }] } })).status).toBe('unavailable')
    expect(deriveRetention(snapshot([])).status).toBe('unavailable')
  })
  it('주 단위는 가입한 주로 묶고, 기록 시작 전 날이 섞인 주는 뺀다', () => {
    const data = deriveRetention(snapshot([], { core: { signup_rows: rows } }), 'week')
    if (data.status !== 'ready') throw new Error('ready 여야 한다')
    expect(data.since).toBe('2026-09-13')
    expect(data.cohorts.map((cohort) => cohort.start)).toEqual(['2026-09-14', '2026-09-21'])
    const first = data.cohorts[0]
    expect(first.size).toBe(2)
    expect(first.cells.map((cell) => cell.count)).toEqual([2, 1])
    expect(first.cells[1].partial).toBe(true)
    expect(first.returned).toBe(1)
    expect(data.next).toEqual({ count: 0, base: 0, pct: null })
  })
  it('코칭·리딩 기준은 그 기능을 처음 쓴 날로 묶고, 다른 기능과 팀은 세지 않는다', () => {
    const act = (actor: string, feature: string, at: string, isTeam = false) => ({ activity_id: `${feature}:${actor}:${at}`, feature, created_at: at, actor, is_team: isTeam })
    const activity_rows = [
      act('a', 'coaching', '2026-09-01T03:00:00Z'), // 9/1 첫 코칭(9/13 전이어도 보인다)
      act('a', 'coaching', '2026-09-09T03:00:00Z'), // +1주
      act('a', 'reading', '2026-09-15T03:00:00Z'), // 리딩은 코칭 기준에서 안 센다
      act('b', 'coaching', '2026-09-02T03:00:00Z'),
      act('t', 'coaching', '2026-09-02T03:00:00Z', true), // 팀
      act('b', 'challenge', '2026-09-08T03:00:00Z'), // 챌린지 업로드는 종합에서만 센다
      act('c', 'challenge', '2026-09-16T03:00:00Z'),
      act('t', 'challenge', '2026-09-16T03:00:00Z', true),
    ]
    const coaching = deriveRetention(snapshot([], { core: { activity_rows } }), 'week', 28, [], 'coaching')
    if (coaching.status !== 'ready') throw new Error('ready 여야 한다')
    expect(coaching.by).toBe('coaching')
    expect(coaching.cohorts[0].start).toBe('2026-08-31')
    expect(coaching.cohorts[0].size).toBe(2)
    expect(coaching.cohorts[0].cells.slice(0, 3).map((cell) => cell.count)).toEqual([2, 1, 0])
    const reading = deriveRetention(snapshot([], { core: { activity_rows } }), 'week', 28, [], 'reading')
    if (reading.status !== 'ready') throw new Error('ready 여야 한다')
    expect(reading.cohorts.map((cohort) => [cohort.start, cohort.size])).toEqual([['2026-09-14', 1], ['2026-09-21', 0]])
    expect(deriveRetention(snapshot([]), 'week', 28, [], 'reading').status).toBe('unavailable')
    const total = deriveRetention(snapshot([], { core: { activity_rows } }), 'week', 28, [], 'total')
    if (total.status !== 'ready') throw new Error('ready 여야 한다')
    expect(total.by).toBe('total')
    expect(total.cohorts.map((cohort) => [cohort.start, cohort.size])).toEqual([['2026-08-31', 2], ['2026-09-07', 0], ['2026-09-14', 1], ['2026-09-21', 0]])
    // a: 코칭 9/1·9/9 + 리딩 9/15, b: 코칭 9/2 + 챌린지 9/8
    expect(total.cohorts[0].cells.slice(0, 3).map((cell) => cell.count)).toEqual([2, 2, 1])
  })
  it('주소의 기준 값이 이상하면 방문', () => {
    expect(parseRetentionBy(new URLSearchParams('c_by=coaching'))).toBe('coaching')
    expect(parseRetentionBy(new URLSearchParams('c_by=total'))).toBe('total')
    expect(parseRetentionBy(new URLSearchParams('c_by=challenge'))).toBe('visit')
  })
  it('일 단위는 가입한 날로 묶고 다음 날이 끝난 코호트만 다음 날 비율에 넣는다', () => {
    const data = deriveRetention(snapshot([], { core: { signup_rows: rows } }), 'day', 7)
    if (data.status !== 'ready') throw new Error('ready 여야 한다')
    expect(data.cohorts[0].start).toBe('2026-09-18')
    const day = data.cohorts.find((cohort) => cohort.start === '2026-09-22')!
    expect(day.label).toBe('9/22 화')
    expect(day.cells.map((cell) => cell.count)).toEqual([1, 1, 0])
    expect(data.next).toEqual({ count: 1, base: 1, pct: 100 })
  })
})

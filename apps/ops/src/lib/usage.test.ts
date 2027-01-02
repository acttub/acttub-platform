import { describe, expect, it } from 'vitest'
import { row, snapshot } from '../test/snapshot'
import { byDevice, coachingIn, comeBack, daysSum, firstDays, joined, weeksAfter } from './usage'
import type { Use } from './uses'

const AS_OF = Date.parse('2026-12-25T14:20:00+09:00'), TODAY = '2026-12-25'
type Join = [actor: string, day: string, active?: string[]]
const signup = ([actor, day, active_days = []]: Join) => ({ actor, signup_at: `${day}T10:00:00+09:00`, platform: '앱', device: 'iOS 앱', active_days })
let id = 0
const use = (actor: string, at: string, feature = 'reading', status = 'completed') => ({ activity_id: `${feature}:${++id}`, feature, status, actor, created_at: `${at}:00+09:00` })
const core = (signups: Join[], activity: object[] = []) => ({ signup_rows: signups.map(signup), activity_rows: activity })
const inside = (data: ReturnType<typeof core>, from: string, to = TODAY) => joined(data, { from, to }, AS_OF)!

describe('가입하고 다시 오기까지', () => {
  it('어디까지 갔는지 센다. 가입한 날 다시 연 것은 다시 온 것이 아니다', () => {
    const people = inside(core([['a', '2026-12-01', ['2026-12-01', '2026-12-09']], ['b', '2026-12-02', ['2026-12-02', '2026-12-04']], ['c', '2026-12-03', ['2026-12-03']]], [use('a', '2026-12-01T11:00'), use('b', '2026-12-02T11:00', 'reading', 'in_progress')]), '2026-12-01')
    expect(comeBack(people, TODAY)).toEqual({ signup: 3, started: 2, completed: 1, again: 2, second: 1 })
  })
  it('들어온 날을 다 적기 전에 가입한 사람이 끼면 다시 왔는지 모른다', () => {
    expect(comeBack(inside(core([['a', '2026-09-12', ['2026-10-01']], ['b', '2026-12-01']]), '2026-09-01'), TODAY)).toMatchObject({ signup: 2, again: null, second: null })
  })
  it('가입하고 7일이 지난 사람이 없으면 둘째 주는 모른다', () => {
    expect(comeBack(inside(core([['a', '2026-12-20', ['2026-12-22']]]), '2026-12-19'), TODAY)).toMatchObject({ again: 1, second: null })
  })
  it('끝낸 것은 기능마다 다르다. 리딩은 다 읽은 것, 코칭은 대화를 닫은 것, 챌린지는 남아 있는 참여작이다', () => {
    const done = (feature: string, status: string, sessions: object[] = []) => {
      const data = { ...core([['a', '2026-12-01']], [{ ...use('a', '2026-12-01T11:00', feature, status), activity_id: `${feature}:p1` }]), sessions }
      return comeBack(inside(data, '2026-12-01'), TODAY).completed
    }
    expect([done('reading', 'completed'), done('reading', 'in_progress'), done('challenge', 'visible'), done('challenge', 'deleted')]).toEqual([1, 0, 1, 0])
    expect(['closed', 'open'].map((coach_status) => done('coaching', 'analyzed', [{ practice_session_id: 'p1', coach_status }]))).toEqual([1, 0])
  })
  it('가입 전에 한 것과 아직 오지 않은 때의 것, 겹친 가입 줄은 세지 않는다', () => {
    const data = core([['a', '2026-12-10'], ['a', '2026-12-10'], ['b', '2026-12-10']], [use('a', '2026-12-09T11:00'), use('b', '2026-12-26T11:00')])
    expect(comeBack(inside(data, '2026-12-01'), TODAY)).toMatchObject({ signup: 2, started: 0, completed: 0 })
  })
  it('가입이나 이용 기록을 못 받으면 0명이 아니라 모르는 것이다', () => {
    expect(joined({ signup_rows: [] }, { from: '2026-12-01', to: TODAY }, AS_OF)).toBeNull()
    expect(joined(null, { from: '2026-12-01', to: TODAY }, AS_OF)).toBeNull()
  })
})

it('처음 사흘은 사흘이 지난 사람만 놓고 센다', () => {
  const people = inside(core([['a', '2026-12-10'], ['b', '2026-12-10'], ['late', '2026-12-11'], ['new', '2026-12-24']], [use('a', '2026-12-10T10:30'), use('b', '2026-12-12T10:00', 'reading', 'in_progress'), use('late', '2026-12-15T10:00'), use('new', '2026-12-24T11:00')]), '2026-12-01')
  expect(firstDays(people, AS_OF)).toEqual({ people: 3, started: 2, completed: 1, wait: 30 * 60_000, waiting: 1, waitingSince: '2026-12-24' })
})

it('가입한 주마다 100명에 몇 명이 다시 왔는지 적고, 덜 지난 주는 비운다', () => {
  const weeks = weeksAfter(core([['a', '2026-11-28', ['2026-11-29', '2026-12-06']], ['b', '2026-11-29', []], ['c', '2026-12-19', ['2026-12-20']]]), { to: TODAY }, TODAY, AS_OF)!
  expect(weeks.map((week) => [week.from, week.people, week.cells])).toEqual([
    ['2026-11-28', 2, [50, 50, 0, 0]], ['2026-12-05', 0, [null, null, null, null]], ['2026-12-12', 0, [null, null, null, null]], ['2026-12-19', 1, [100, null, null, null]],
  ])
})

it('기기는 연습한 횟수가 아니라 사람으로 센다', () => {
  const on = (actor: string, platform: string, device: string) => ({ actor, platform, device }) as Use
  expect(byDevice([on('a', '앱', 'iOS 앱'), on('a', '앱', 'iOS 앱'), on('b', '앱', '안드로이드 앱'), on('c', '앱', 'iOS 앱')])).toEqual([['iPhone', 2], ['안드로이드', 1]])
})

describe('코칭', () => {
  const span = { from: '2026-12-19', to: TODAY }
  const at = '2026-12-20T03:00:00Z'
  it('끝난 모습과 답한 횟수를 센다', () => {
    const got = coachingIn(snapshot([
      row({ created_at: at, close_reason: 'exhausted', turns_actor: 3 }), row({ created_at: at, close_reason: 'user_ended', turns_actor: 8 }), row({ created_at: at, status: 'failed', coach_session_id: null, turns_actor: 0 }), row({ created_at: at, is_team: true }), row({ created_at: '2026-12-01T00:00:00Z' }),
    ]), span, AS_OF)!
    expect(got).toMatchObject({ all: 3, finished: 2, answered: 2, answers: 3 })
    expect(got.turns.map((each) => each.count)).toEqual([0, 1, 0, 1])
    expect(got.ends.find((end) => end.key === 'failed')).toEqual({ key: 'failed', text: '영상 분석 실패', count: 1 })
  })
  it('서버가 주는 1,000개보다 오래된 날이 끼면 모르는 것이다', () => {
    const rows = Array.from({ length: 1_000 }, (_, n) => row({ created_at: n ? at : '2026-12-19T12:00:00Z' }))
    expect(coachingIn(snapshot(rows), span, AS_OF)).toBeNull()
    expect(coachingIn(snapshot(rows), { from: '2026-12-20', to: TODAY }, AS_OF)?.all).toBe(999)
  })
})

it('날마다 센 수는 기간의 첫날까지 왔을 때만 더한다', () => {
  const days = [{ date: '2026-12-01', likes: 2, comments: 1 }, { date: '2026-12-02', likes: 3, comments: null }]
  expect(daysSum(days, { from: '2026-12-01', to: '2026-12-02' }, 'likes', 'comments')).toBe(6)
  expect(daysSum(days, { from: '2026-11-30', to: '2026-12-02' }, 'likes')).toBeNull()
  expect(daysSum(undefined, { from: '2026-12-01', to: '2026-12-02' }, 'likes')).toBeNull()
})

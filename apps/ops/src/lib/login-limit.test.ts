import { expect, it } from 'vitest'
import { clearFailures, isBlocked, recordFailure, trackedVisitors, visitorOf } from './login-limit'

const MIN = 60_000
const fail = (key: string, times: number, now: number) => { for (let i = 0; i < times; i++) recordFailure(key, now) }

it('열 번 틀리면 그때부터 10분 막고, 다른 방문자는 막지 않는다', () => {
  fail('a', 9, 0)
  expect(isBlocked('a', 0)).toBe(false)
  fail('a', 1, 5 * MIN)
  expect(isBlocked('a', 15 * MIN - 1)).toBe(true)
  expect(isBlocked('b', 5 * MIN)).toBe(false)
  expect(isBlocked('a', 15 * MIN)).toBe(false)
})

it('10분이 지난 실패는 세지 않고, 맞히면 처음부터 센다', () => {
  fail('c', 9, 100 * MIN)
  fail('c', 1, 110 * MIN)
  expect(isBlocked('c', 110 * MIN)).toBe(false)
  fail('c', 8, 110 * MIN)
  clearFailures('c')
  fail('c', 1, 110 * MIN)
  expect(isBlocked('c', 110 * MIN)).toBe(false)
})

it('끝난 기록은 다음 실패 때 지운다', () => {
  for (let i = 0; i < 50; i++) recordFailure(`old-${i}`, 200 * MIN)
  recordFailure('new', 210 * MIN)
  expect(trackedVisitors()).toBe(1)
})

it('방문자 주소는 Cloudflare 가 붙인 값에서만 읽는다', () => {
  expect(visitorOf(new Headers({ 'cf-connecting-ip': '192.0.2.1', 'x-forwarded-for': '198.51.100.9' }))).toBe('192.0.2.1')
  expect(visitorOf(new Headers({ 'x-forwarded-for': '198.51.100.9, 192.0.2.2' }))).toBe('192.0.2.2')
  expect(visitorOf(new Headers())).toBe('direct')
})

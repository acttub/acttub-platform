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

it('주소를 바꿔 가며 틀려도 기록은 5만 개까지만 쥔다', () => {
  for (let i = 0; i < 50_100; i++) recordFailure(`many-${i}`, 300 * MIN)
  expect(trackedVisitors()).toBe(50_000)
})

it('IPv6 는 앞 세 묶음이 같으면 한 방문자다', () => {
  const visitor = (ip: string) => visitorOf(new Headers({ 'cf-connecting-ip': ip }))
  const same = ['2001:db8:1:2::1', '2001:db8:1:ffff::1', '2001:DB8:1:2:a:b:c:d', '2001:0db8:0001:0002::9', '2001:db8:1::9']
  expect(new Set(same.map(visitor))).toEqual(new Set(['2001:db8:1']))
  expect(visitor('2600:3c01::f03c:91ff:fe00:1')).toBe('2600:3c01:0')
  expect(visitor('2001::5:1:2:3:4')).toBe('2001:0:0')
  expect(visitor('2001:db8:2:2::1')).not.toBe(visitor('2001:db8:1:2::1'))
  expect(visitor('fe80::1%en-1')).toBe('fe80:0:0')
  expect(visitor('::ffff:192.0.2.1')).toBe('::ffff:192.0.2.1')
})

it('방문자 주소는 Cloudflare 가 붙인 값에서만 읽는다', () => {
  expect(visitorOf(new Headers({ 'cf-connecting-ip': '192.0.2.1', 'x-forwarded-for': '198.51.100.9' }))).toBe('192.0.2.1')
  expect(visitorOf(new Headers({ 'x-forwarded-for': '198.51.100.9, 192.0.2.2' }))).toBe('192.0.2.2')
  expect(visitorOf(new Headers())).toBe('direct')
})

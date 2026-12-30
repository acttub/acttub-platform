import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { checkPassword, isLoggedIn, makeSessionValue, signIn } from './admin-auth'

const ops = new URL('https://ops.acttub.com/ops')
const ads = new URL('https://ads.acttub.com/ops')
const from = (url: URL, ip = '192.0.2.1') => new Request(url, { headers: { 'cf-connecting-ip': ip } })
const withCookie = (url: URL, value: string) => new Request(url, { headers: { cookie: `acttub_ops=${value}` } })

describe('광고 관리 주소는 비밀번호와 세션이 따로다', () => {
  beforeEach(() => {
    process.env.ADMIN_SECRET = 'test-secret'
    process.env.ADMIN_PASSWORD = 'ops-pw'
    process.env.ADS_ADMIN_PASSWORD = 'ads-pw'
  })
  afterEach(() => {
    vi.useRealTimers()
    delete process.env.ADMIN_SECRET
    delete process.env.ADMIN_PASSWORD
    delete process.env.ADS_ADMIN_PASSWORD
  })

  it('주소마다 자기 비밀번호만 받는다', async () => {
    expect(await checkPassword('ads-pw', from(ads))).toBeNull()
    expect(await checkPassword('ops-pw', from(ops))).toBeNull()
    expect(await checkPassword('ops-pw', from(ads))).toMatchObject({ status: 200 })
    expect(await checkPassword('ads-pw', from(ops))).toMatchObject({ status: 200 })
  })

  it('광고 관리 쿠키로는 ops 에 못 들어가고, 반대도 마찬가지다', async () => {
    const adsCookie = makeSessionValue(from(ads))
    const opsCookie = makeSessionValue(from(ops))
    expect(isLoggedIn(withCookie(ads, adsCookie))).toBe(true)
    expect(isLoggedIn(withCookie(ops, adsCookie))).toBe(false)
    expect(isLoggedIn(withCookie(ops, opsCookie))).toBe(true)
    expect(isLoggedIn(withCookie(ads, opsCookie))).toBe(false)
  })

  it('만료초를 늘리거나 숫자가 아닌 글자를 섞으면 받지 않는다', async () => {
    const [expires, sig] = makeSessionValue(from(ops)).split('.')
    for (const changed of [`${Number(expires) + 1}.${sig}`, `ads:${expires}.${sig}`, `${expires} .${sig}`, `${expires}.`, `.${sig}`]) {
      expect(isLoggedIn(withCookie(ops, changed))).toBe(false)
    }
  })

  it('세션은 8시간이다. https 가 아닌 로컬 개발에서만 Secure 를 뺀다', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: 0 })
    const set = vi.fn()
    for (const [url, secure] of [[ops, true], [new URL('http://localhost:4321/ops'), false]] as const) {
      signIn({ set } as never, from(url))
      expect(set).toHaveBeenLastCalledWith('acttub_ops', expect.any(String), { path: '/', httpOnly: true, secure, sameSite: 'strict', maxAge: 8 * 3600 })
    }
    const mine = withCookie(ops, set.mock.calls[0][1])
    vi.setSystemTime(8 * 3_600_000 - 1)
    expect(isLoggedIn(mine)).toBe(true)
    vi.setSystemTime(8 * 3_600_000)
    expect(isLoggedIn(mine)).toBe(false)
  })

  it('한꺼번에 열 번 틀리면 맞는 비밀번호도 429 로 거절하고, 다른 방문자는 들어온다', async () => {
    const wrong = await Promise.all(Array.from({ length: 11 }, () => checkPassword('x', from(ops, '192.0.2.9'))))
    expect(wrong.map((denied) => denied?.status)).toEqual([...Array(10).fill(200), 429])
    expect(await checkPassword('ops-pw', from(ops, '192.0.2.9'))).toMatchObject({ status: 429 })
    expect(await checkPassword('ops-pw', from(ops, '192.0.2.8'))).toBeNull()
    // 열 번이 되기 전에 맞히면 처음부터 다시 센다.
    for (let round = 0; round < 2; round++) {
      await Promise.all(Array.from({ length: 9 }, () => checkPassword('x', from(ops, '192.0.2.7'))))
      expect(await checkPassword('ops-pw', from(ops, '192.0.2.7'))).toBeNull()
    }
    // 광고 관리 비밀번호를 맞혀도 ops 쪽 횟수는 그대로다.
    expect(await checkPassword('ads-pw', from(ads, '192.0.2.9'))).toBeNull()
    expect(await checkPassword('ops-pw', from(ops, '192.0.2.9'))).toMatchObject({ status: 429 })
  })
})

import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { checkPassword, isLoggedIn, makeSessionValue } from './admin-auth'

const ops = new URL('https://ops.acttub.com/ops')
const ads = new URL('https://ads.acttub.com/ops')
const withCookie = (url: URL, value: string) => new Request(url, { headers: { cookie: `acttub_ops=${value}` } })

describe('광고 관리 주소는 비밀번호와 세션이 따로다', () => {
  beforeEach(() => {
    process.env.ADMIN_SECRET = 'test-secret'
    process.env.ADMIN_PASSWORD = 'ops-pw'
    process.env.ADS_ADMIN_PASSWORD = 'ads-pw'
  })
  afterEach(() => {
    delete process.env.ADMIN_SECRET
    delete process.env.ADMIN_PASSWORD
    delete process.env.ADS_ADMIN_PASSWORD
  })

  it('주소마다 자기 비밀번호만 받는다', async () => {
    expect(await checkPassword('ads-pw', ads)).toBe(true)
    expect(await checkPassword('ops-pw', ops)).toBe(true)
    expect(await checkPassword('ops-pw', ads)).toBe(false)
    expect(await checkPassword('ads-pw', ops)).toBe(false)
  })

  it('광고 관리 쿠키로는 ops 에 못 들어가고, 반대도 마찬가지다', async () => {
    const adsCookie = await makeSessionValue(ads)
    const opsCookie = await makeSessionValue(ops)
    expect(await isLoggedIn(withCookie(ads, adsCookie))).toBe(true)
    expect(await isLoggedIn(withCookie(ops, adsCookie))).toBe(false)
    expect(await isLoggedIn(withCookie(ops, opsCookie))).toBe(true)
    expect(await isLoggedIn(withCookie(ads, opsCookie))).toBe(false)
  })

  it('주소를 안 주면 지금까지처럼 ops 기준이다', async () => {
    expect(await checkPassword('ops-pw')).toBe(true)
    expect(await isLoggedIn(withCookie(ops, await makeSessionValue()))).toBe(true)
  })
})

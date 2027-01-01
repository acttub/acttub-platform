import { afterEach, describe, expect, it, vi } from 'vitest'
import { POST } from '../pages/ops/app-ads.json'
import { checked } from '../test/checked'
import { fakeApi } from '../test/fake-api'
import { press } from '../test/press'
import { adFrequency, buildFrequencyBody as build } from './app-ads'

const buildFrequencyBody = checked(build)
const ok = { window_minutes: 10, window_cap: 5, first_day_cap: 3 }
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

describe('얼마나 자주 보일지', () => {
  it('운영 API 응답은 정수 셋일 때만 받는다', async () => {
    fakeApi(ok)
    expect(await adFrequency()).toEqual(ok)
    for (const bad of [{ ...ok, window_cap: '5' }, { ...ok, first_day_cap: 1.5 }, null]) {
      fakeApi(bad)
      await expect(adFrequency()).rejects.toThrow('서버가 준 값의 모양이 달라져 읽지 못했어요.')
    }
  })
  it('단위를 붙여 적은 것도 받고, 범위를 넘거나 숫자가 아니면 받지 않는다', () => {
    expect(buildFrequencyBody({ window_minutes: '30분', window_cap: ' 4 개', first_day_cap: '0' })).toEqual({ ok: true, body: { window_minutes: 30, window_cap: 4, first_day_cap: 0 } })
    expect(buildFrequencyBody({ window_minutes: 1440, window_cap: 0, first_day_cap: 100 }).ok).toBe(true)
    for (const bad of [{ ...ok, window_minutes: 0 }, { ...ok, window_minutes: '1441분' }, { ...ok, window_cap: -1 }, { ...ok, window_cap: '-1개' }, { ...ok, window_cap: 101 }, { ...ok, first_day_cap: '2.5' }, { ...ok, first_day_cap: '' }, {}, null]) expect(buildFrequencyBody(bad).ok).toBe(false)
  })
  it('바꾸면 어떻게 되었는지 알리고, 되돌리면 바꾸기 전으로 보낸다', async () => {
    let now = ok
    const { api } = fakeApi((init: RequestInit) => Response.json(init.method === 'PUT' ? (now = JSON.parse(String(init.body))) : now))
    const [status, answer] = await press(POST, { window_minutes: '60분', window_cap: '4개', first_day_cap: '2개' })
    expect([status, answer]).toEqual([200, { done: '한 사람에게 1시간에 4개까지 보여요', undo: ok }])
    expect([String(api.mock.calls[1][0]), now]).toEqual(['https://acttub.com/v2/admin/ad-settings', { window_minutes: 60, window_cap: 4, first_day_cap: 2 }])
    await press(POST, answer.undo)
    expect(now).toEqual(ok)
  })
  it('고쳐야 할 것은 서버를 부르기 전에 알린다', async () => {
    const { api } = fakeApi(ok)
    expect(await press(POST, { ...ok, window_cap: '101개' })).toEqual([422, { error: '개수는 0개부터 100개까지 정할 수 있어요.' }])
    expect(api).not.toHaveBeenCalled()
  })
})

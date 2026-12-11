import { describe, expect, it, vi } from 'vitest'
import { buildFrequencyBody, frequencyLabel, parseFrequency, windowLabel } from './app-ads-frequency'
import { createAppAdsHandler } from './app-ads-route'
import { AppAdError } from './app-ads'

const ok = { window_minutes: 10, window_cap: 5, first_day_cap: 3 }
const post = (body: unknown) =>
  new Request('https://ops.acttub.com/ops/app-ads.json', { method: 'POST', headers: { 'Content-Type': 'application/json', origin: 'https://ops.acttub.com' }, body: JSON.stringify(body) })

describe('광고 빈도 설정', () => {
  it('운영 API 응답은 정수 셋일 때만 받는다', () => {
    expect(parseFrequency(ok)).toEqual(ok)
    expect(parseFrequency({ ...ok, window_cap: '5' })).toBeNull()
    expect(parseFrequency({ ...ok, first_day_cap: 1.5 })).toBeNull()
    expect(parseFrequency(null)).toBeNull()
  })

  it('저장 전에 범위를 검사한다(시간 1~1440, 개수 0~100)', () => {
    expect(buildFrequencyBody(ok)).toEqual({ ok: true, body: ok })
    expect(buildFrequencyBody({ window_minutes: 1440, window_cap: 0, first_day_cap: 100 }).ok).toBe(true)
    for (const bad of [{ ...ok, window_minutes: 0 }, { ...ok, window_minutes: 1441 }, { ...ok, window_cap: -1 }, { ...ok, window_cap: 101 }, { ...ok, first_day_cap: 2.5 }, { ...ok, first_day_cap: '3' }, {}, null]) {
      expect(buildFrequencyBody(bad).ok).toBe(false)
    }
  })

  it('문구를 읽기 쉽게 만든다', () => {
    expect(frequencyLabel(ok)).toBe('10분에 5개까지 · 가입 첫날 3개')
    expect(windowLabel(60)).toBe('1시간')
    expect(windowLabel(90)).toBe('90분')
    expect(windowLabel(1440)).toBe('24시간')
  })

  it('라우트: 읽기는 설정을 돌려주고, 서버에 경로가 없으면(404) 오류 대신 pending 이다', async () => {
    const call = vi.fn(async () => ok)
    const handler = createAppAdsHandler({ authenticate: async () => true, call: call as never })
    const read = await handler(new Request('https://ops.acttub.com/ops/app-ads.json?action=settings'))
    expect(await read.json()).toEqual({ settings: ok })
    expect(call).toHaveBeenCalledWith('/ad-settings')

    const missing = vi.fn(async () => { throw new AppAdError('운영 API에 광고 경로가 아직 없습니다.', 502, 404) })
    const pending = await createAppAdsHandler({ authenticate: async () => true, call: missing as never })(new Request('https://ops.acttub.com/ops/app-ads.json?action=settings'))
    expect(pending.status).toBe(200)
    expect(await pending.json()).toMatchObject({ settings: null, pending: true })
  })

  it('라우트: 저장은 검사를 통과한 값만 PUT 으로 보낸다', async () => {
    const call = vi.fn(async () => ({ window_minutes: 30, window_cap: 4, first_day_cap: 2 }))
    const handler = createAppAdsHandler({ authenticate: async () => true, call: call as never })
    const bad = await handler(post({ action: 'settings', settings: { ...ok, window_cap: 101 } }))
    expect(bad.status).toBe(422)
    expect(call).not.toHaveBeenCalled()
    const saved = await handler(post({ action: 'settings', settings: { window_minutes: 30, window_cap: 4, first_day_cap: 2 } }))
    expect(saved.status).toBe(200)
    expect(call).toHaveBeenCalledWith('/ad-settings', { method: 'PUT', body: { window_minutes: 30, window_cap: 4, first_day_cap: 2 } })
  })
})

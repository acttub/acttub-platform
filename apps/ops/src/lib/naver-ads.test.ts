import { expect, it } from 'vitest'
import { deriveNaverAds, naverState } from './naver-ads'

it('구역이 없거나 모으지 못했으면 빈 것으로 읽고, 모은 것으로 치지 않는다', () => {
  for (const section of [undefined, { ok: false, error: '키 없음', data: null }]) expect(deriveNaverAds(section)).toMatchObject({ ok: false, campaigns: [], daily: [], totals: { cost: null } })
})

it('빠지거나 틀린 칸은 0이 아니라 모르는 것으로 둔다. 날짜가 없는 날은 뺀다', () => {
  const got = deriveNaverAds({ ok: true, data: {
    window: { since: '2026-09-08' }, totals: { clicks: 2, cost: 'x' },
    campaigns: [{ name: '네이버검색', status: 'ELIGIBLE' }, { status: 'PAUSED' }], daily: [{ date: '2026-10-07', clicks: 2, cost: 240 }, { cost: 1 }],
  } })
  expect(got).toEqual({
    ok: true, window: { since: '2026-09-08' }, totals: { clicks: 2, cost: null },
    campaigns: [{ name: '네이버검색', status: 'ELIGIBLE', status_reason: null }, { name: '이름 없음', status: 'PAUSED', status_reason: null }], daily: [{ date: '2026-10-07', clicks: 2, cost: 240 }],
  })
})

it('멈춘 까닭이 검사 중이면 그렇게 적는다', () => {
  const states = [['ELIGIBLE', null], ['PAUSED', 'BUSINESS_CHANNEL_UNDER_REVIEW'], ['PAUSED', 'CAMPAIGN_PAUSED'], [null, null]] as const
  expect(states.map(([status, status_reason]) => naverState({ status, status_reason }))).toEqual(['켜짐', '검사 중', '멈춤', '멈춤'])
})

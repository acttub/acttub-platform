import { describe, expect, it } from 'vitest'
import { snapshot } from '../test/snapshot'
import { isLate, lateStory, readFeeds, readWarnings } from './feeds'

const NOW = Date.parse('2026-12-25T14:20:00+09:00'), HOUR = 3_600_000
const at = (hours: number) => new Date(NOW + hours * HOUR).toISOString()
const ok = { ok: true, error: null, data: {} }
const stale = (hours: number) => ({ ...ok, data: { stale: true, fetched_at: at(-hours) } })
const feeds = (sections: object, generated_at = at(-0.1), backup: string | null = at(-10), core: object = { source: 'live', as_of: at(0) }) =>
  readFeeds({ ...snapshot([], { core, sections }), generated_at } as never, backup, NOW)
const lateness = (...given: Parameters<typeof feeds>) => Object.fromEntries(feeds(...given).map((feed) => [feed.key, feed.late]))

describe('자료가 제때 들어오나', () => {
  it('모두 들어오면 늦은 것이 없다. 아무것도 오지 않은 자료는 늦은 것이다', () => {
    expect(lateness({ ads: ok, social: ok })).toEqual({ core: 0, ads: 0, social: 0, backup: 0 })
    expect(lateness({ ads: ok }).social).toBeNull()
  })
  it('구역 하나가 실패하거나 수집이 멈추면 그때부터 늦은 것이다', () => {
    expect(lateness({ ads: stale(2), social: ok })).toMatchObject({ ads: 2 * HOUR, social: 0 })
    expect(lateness({ ads: { ok: false, error: '실패', data: null } }).ads).toBeNull()
    expect(lateness({ ads: ok }, at(-3)).ads).toBe(3 * HOUR)
  })
  it('운영 숫자를 바로 세지 못하면 마지막으로 센 때부터 늦은 것이다', () => {
    expect(lateness({}, at(-0.1), at(-10), { source: 'backup', as_of: at(-10) }).core).toBe(10 * HOUR)
  })
  it('백업은 하루 한 번이라 서른 시간까지 기다린다', () => {
    expect([lateness({}).backup, lateness({}, at(-0.1), at(-40)).backup, lateness({}, at(-0.1), null).backup]).toEqual([0, 40 * HOUR, null])
  })
})

describe('늦은 자료를 말하기', () => {
  const story = (...given: Parameters<typeof feeds>) => lateStory(feeds(...given).filter(isLate), NOW)
  it('하나면 그 이름으로, 한 화면의 것이 여럿이면 화면 이름으로 묶는다', () => {
    expect(story({ ads: stale(2), social: ok })).toEqual({ title: '메타와 네이버 광고 자료가 두 시간째 안 들어와요', detail: '유입 화면의 광고 숫자는 12:20 것이에요.', since: '12:20' })
    expect(story({ ads: stale(2), social: stale(2) })).toMatchObject({ title: '유입 자료가 두 시간째 안 들어와요', detail: '유입 화면의 광고 숫자와 우리 글 숫자는 12:20 것이에요.' })
  })
  it('화면이 다르면 몇 가지인지 적고, 언제부터인지 모르면 때를 적지 않는다', () => {
    expect(story({ ads: { ok: false, error: '실패', data: null }, social: ok }, at(-0.1), at(-40))).toEqual({ title: '자료 2가지가 제때 안 들어와요', detail: '유입 화면의 광고 숫자가 비어 있거나 모자라요. 백업 기록은 12월 23일 것이에요.', since: null })
  })
})

it('열나흘 안에 끝나는 열쇠와 하루 안에 실패한 AI 작업만 알린다', () => {
  const tokens = { ok: true, data: { items: [{ name: 'Meta 토큰', days_remaining: 9 }, { name: '다른 토큰', days_remaining: 40 }] } }
  const operations = [{ kind: 'analyze', status: 'failed', h24: 2 }, { kind: 'report', status: 'failed', h24: 0 }, { kind: 'report', status: 'done', h24: 9 }]
  expect(readWarnings(snapshot([], { core: { operations }, sections: { tokens } }) as never).map((warning) => warning.title)).toEqual(['Meta 토큰이 9일 뒤 끝나요', '영상 분석 작업이 하루 사이 2번 실패했어요'])
})

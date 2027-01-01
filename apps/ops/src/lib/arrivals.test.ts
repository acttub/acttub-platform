import { describe, expect, it, vi } from 'vitest'
import { adMoney, adRows, arrivals, byLink, byPlace, firstHeard, ourPosts, placeOf, UNKNOWN_PLACE } from './arrivals'
import { signups } from './signups'

const AS_OF = Date.parse('2026-12-25T14:20:00+09:00'), TODAY = '2026-12-25'
const WEEK = { from: '2026-12-19', to: TODAY }
type Origin = { channel?: string; medium?: string; campaign?: string; ad_creative?: string }
type Join = [actor: string, day: string, origin: Origin | null, more?: object]
function people(rows: Join[]) {
  const core = {
    signup_rows: rows.map(([actor, day, , more]) => ({ actor, signup_at: `${day}T10:00:00+09:00`, platform: '앱', device: 'iOS 앱', active_days: [], ...more })), activity_rows: [],
    signup_attributions: rows.flatMap(([actor, , origin]) => (origin ? [{ actor, ...origin }] : [])),
  }
  return arrivals(signups(core, { asOfMs: AS_OF }))
}
const META = { channel: 'facebook.business', campaign: '겨울 모음', ad_creative: '첫 소재' }
const stored = (ads: object | null, naver: object | null = null) => ({
  generated_at: '2026-12-25T05:14:00Z', sections: { ads: { ok: !!ads, data: ads && { fetched_at: '2026-12-25T05:14:00Z', ...ads } }, naver_ads: { ok: !!naver, data: naver && { fetched_at: '2026-12-25T05:14:00Z', ...naver } } },
})

describe('온 곳', () => {
  it.each([
    [{ channel: 'instagram', medium: 'social' }, '인스타그램 우리 글', null], [{ channel: 'instagram', medium: 'paid_social' }, '메타 광고', 'meta'], [{ channel: 'facebook.business' }, '메타 광고', 'meta'], [{ channel: 'restricted' }, '메타 광고', 'meta'],
    [{ channel: 'naver', medium: 'cpc' }, '네이버 검색 광고', 'naver'], [{ channel: 'naver', medium: 'organic' }, '네이버', null], [{ channel: 'google.adwords' }, '구글 광고', 'other'], [{ channel: 'newsletter', medium: 'email' }, '메일', null],
    [{ channel: 'Some-Blog' }, 'some-blog', null], [{ channel: 'unattributed' }, UNKNOWN_PLACE, null], [null, UNKNOWN_PLACE, null],
  ])('%j', (origin, name, ad) => expect(placeOf(origin)).toEqual({ name, ad }))

  it('많이 온 곳부터 적고 모르는 것은 맨 아래에 둔다', () => {
    const rows = byPlace(people([['a', '2026-12-20', null], ['b', '2026-12-20', null], ['c', '2026-12-20', { channel: 'threads' }]]), TODAY)
    expect(rows.map((row) => [row.name, row.signup])).toEqual([['스레드', 1], [UNKNOWN_PLACE, 2]])
  })
  it('이름을 붙인 링크는 광고를 빼고 온 곳과 이름마다 센다', () => {
    const link = { channel: 'instagram', medium: 'social', campaign: 'dec-lines' }
    expect(byLink(people([['a', '2026-12-20', link], ['b', '2026-12-21', link], ['c', '2026-12-21', META], ['d', '2026-12-21', { channel: 'threads' }]]), TODAY)).toMatchObject([{ name: 'dec-lines', place: '인스타그램 우리 글', signup: 2 }])
  })
  it('처음 알게 된 곳은 물어본 가입이 있을 때만 센다', () => {
    expect(firstHeard(people([['a', '2026-12-20', null]]))).toBeNull()
    expect(firstHeard(people([['a', '2026-12-20', null, { discovery_answered: false }]]))).toEqual({ answered: 0, rows: [] })
  })
})

describe('광고에 쓴 돈', () => {
  const daily = [{ date: '2026-12-18', spend: 900 }, { date: '2026-12-20', spend: 3_000 }, { date: '2026-12-21', spend: 1_000 }]
  it('기간의 돈을 더해 그 광고로 온 사람으로 나눈다', () => {
    const own = people([['a', '2026-12-20', META], ['b', '2026-12-21', META], ['c', '2026-12-21', { channel: 'threads' }]])
    expect(adMoney(stored({ daily }), own, WEEK, TODAY)).toEqual({ spent: 4_000, missing: ['네이버'], joined: 2, again: 0, perJoin: 2_000, perAgain: null })
  })
  it('돈을 모르는 광고로 온 사람은 한 명에 든 돈에서 뺀다', () => {
    const own = people([['a', '2026-12-20', META], ['b', '2026-12-21', { channel: 'naver', medium: 'cpc' }]])
    expect(adMoney(stored({ daily }), own, WEEK, TODAY)).toMatchObject({ joined: 2, perJoin: 4_000 })
  })
  it('받은 날보다 오래된 기간이면 모르는 것이다', () => {
    expect(adMoney(stored({ daily }), people([]), { from: '2026-11-01', to: TODAY }, TODAY)).toMatchObject({ spent: null, perJoin: null, missing: ['메타', '네이버'] })
    expect(adMoney(stored(null), null, WEEK, TODAY)).toMatchObject({ spent: null, joined: null })
  })
})

describe('광고마다', () => {
  const ad = (more: object) => ({ campaign_name: '겨울 모음', ad_name: '첫 소재', effective_status: 'ACTIVE', start_time: '2026-12-10T00:00:00+09:00', spend: 9_000, spend_7d: 2_000, link_clicks: 40, link_clicks_7d: 8, ...more })
  const own = people([['early', '2026-12-05', META], ['a', '2026-12-12', META], ['b', '2026-12-20', META], ['lost', '2026-12-20', { channel: 'restricted' }]])
  it('지난 7일이면 7일 값을, 아니면 켠 뒤 모두를 켠 뒤에 온 사람으로 나눈다', () => {
    const ads = stored({ ads: [ad({})], basis: { window_7d: { date_start: '2026-12-18', date_stop: '2026-12-24' } } })
    expect(adRows(ads, own, WEEK, true, false, TODAY)).toMatchObject({ unnamed: 1, rows: [{ name: '첫 소재', where: '메타 · 겨울 모음', spent: 2_000, clicks: 8, joined: 1, perJoin: 2_000 }] })
    expect(adRows(ads, own, { from: '2026-11-28', to: TODAY }, false, false, TODAY).rows).toMatchObject([{ spent: 9_000, clicks: 40, joined: 2, perJoin: 4_500 }])
  })
  it('가입에 광고 이름이 붙기 전에 켠 광고는 한 명에 든 돈을 적지 않는다', () => {
    expect(adRows(stored({ ads: [ad({ start_time: '2026-10-01T00:00:00+09:00' })] }), own, { from: '2026-11-28', to: TODAY }, false, false, TODAY).rows[0]).toMatchObject({ joined: 3, perJoin: null })
  })
  it('그 기간에 나가지 않은 광고는 지난 광고로 나눈다', () => {
    const ads = stored({ ads: [ad({}), ad({ ad_name: '옛 소재', effective_status: 'PAUSED', spend_7d: 0, start_time: '2026-10-10T00:00:00+09:00', end_time: '2026-10-20T00:00:00+09:00' })] })
    expect(adRows(ads, own, WEEK, true, false, TODAY)).toMatchObject({ rows: [{ name: '첫 소재' }], others: 1 })
    expect(adRows(ads, own, WEEK, true, true, TODAY)).toMatchObject({ rows: [{ name: '옛 소재' }], others: 1 })
  })
  it.each([
    ['켜짐', { impressions: 10 }], ['아직 안 나감', { impressions: 0 }], ['검사 중', { effective_status: 'PENDING_REVIEW' }], ['멈춤', { effective_status: 'PAUSED', impressions: 10 }],
    ['끝남', { impressions: 10, end_time: '2026-12-24T00:00:00+09:00' }], ['곧 시작', { start_time: '2026-12-26T00:00:00+09:00', created_time: '2026-12-20T00:00:00+09:00' }],
  ])('메타 광고의 상태는 일정을 먼저 본다: %s', (state, more) => {
    vi.useFakeTimers({ now: AS_OF, toFake: ['Date'] })
    expect(adRows(stored({ ads: [ad(more)] }), own, WEEK, true, false, TODAY).rows[0].state).toBe(state)
    vi.useRealTimers()
  })
  it('광고 자료를 못 받았으면 빈 목록과 가른다', () => {
    expect(adRows(stored(null), own, WEEK, true, false, TODAY)).toMatchObject({ ready: false, rows: [] })
  })
})

it('우리 글은 세 곳을 모아 새것부터 적고, 못 받은 곳을 알린다', () => {
  const social = { ok: true, data: { threads: { posts: [{ head: '스레드 글\n둘째 줄', metrics: { views: 10, likes: 1, replies: 2 }, posted_at: '2026-12-20T00:00:00Z' }] }, x: { posts: [{ head: '', metrics: { impression_count: 3 }, posted_at: '2026-12-22T00:00:00Z' }] } } }
  const { posts, ready, failed } = ourPosts({ generated_at: '2026-12-25T05:14:00Z', sections: { social } })
  expect(posts.map((post) => [post.where, post.words, post.views, post.comments])).toEqual([['x', '(글 없이 올림)', 3, null], ['threads', '스레드 글', 10, 2]])
  expect([ready, failed]).toEqual([true, ['인스타그램']])
})
it('인스타그램 글의 본 횟수를 적고, 이번에 못 모았어도 전에 모은 글은 보인다', () => {
  const posts = [{ caption: '첫 줄\n둘째 줄', permalink: 'https://www.instagram.com/p/a/', insights: { views: 640 }, likes: 30, comments: 2, posted_at: '2026-12-21T00:00:00Z' }]
  const { posts: [post], followers, failed } = ourPosts({ generated_at: '2026-12-25T05:14:00Z', sections: { instagram_organic: { ok: false, data: { posts, account: { followers: 2_184 } } } } })
  expect(post).toMatchObject({ where: 'instagram', words: '첫 줄', views: 640, likes: 30, comments: 2 })
  expect([followers, failed]).toEqual([2_184, ['인스타그램', '스레드와 X']])
})

import { describe, expect, it } from 'vitest'
import type { AppAd } from './app-ads'
import { aboutAd, clickWord, endingSoon, endOfKstDay, endsAtToDate, isWaiting, opensWord, ranLately, shareWord, slotsWord, sortAds, spanOf, startOfKstDay, stateOf, thumbOf, windowLabel } from './app-ads-view'
import { kstDate } from './days'

const base: AppAd = {
  id: '00112233-4455-6677-8899-aabbccddeeff', kind: 'direct', status: 'active', slots: [], audience: 'all', priority: 0,
  advertiser_name: '학원', headline: null, body: null, image_large_banner: null, image_banner: null, image_medium_rectangle: null,
  image_large_banner_url: null, image_banner_url: null, image_medium_rectangle_url: null, link_url: 'https://www.e.com/winter/', app_path: null,
  starts_at: null, ends_at: null, start_date: null, end_date: null, created_at: '2026-10-01T00:00:00+09:00', updated_at: '2026-10-01T00:00:00+09:00', impressions: 10, clicks: 1, share_percent: 100,
}
const ad = (patch: Partial<AppAd>): AppAd => ({ ...base, ...patch, start_date: kstDate(patch.starts_at), end_date: endsAtToDate(patch.ends_at ?? null) })
// 2026-10-29 12:00 KST
const NOW = Date.parse('2026-10-29T03:00:00Z')

describe('지금의 모습', () => {
  it('기간이 지난 광고는 켜진 채 남아 있어도 끝난 것이고, 시작 전인 광고는 켜졌지만 기다리는 중이다', () => {
    expect([stateOf(ad({}), NOW), stateOf(ad({ ends_at: endOfKstDay('2026-10-28') }), NOW), stateOf(ad({ ends_at: endOfKstDay('2026-10-29') }), NOW), stateOf(ad({ status: 'paused' }), NOW)]).toEqual(['active', 'ended', 'active', 'paused'])
    expect([isWaiting(ad({ starts_at: startOfKstDay('2026-10-30') }), NOW), isWaiting(ad({ starts_at: startOfKstDay('2026-10-29') }), NOW), isWaiting(ad({ status: 'paused', starts_at: startOfKstDay('2026-10-30') }), NOW)]).toEqual([true, false, false])
  })
  it('곧 끝나는 광고는 켜진 것 가운데 7일 안에 끝나는 것만, 빠른 순이다', () => {
    const rows = [['A', '2026-11-05'], ['B', '2026-10-29'], ['C', '2026-11-06'], ['지난 것', '2026-10-28']].map(([advertiser_name, day]) => ad({ advertiser_name, ends_at: endOfKstDay(day) }))
    expect(endingSoon([...rows, ad({ status: 'paused', ends_at: endOfKstDay('2026-10-30') }), ad({})], NOW).map((row) => [row.advertiser_name, row.end_date])).toEqual([['B', '2026-10-29'], ['A', '2026-11-05']])
  })
  it('어제 수는 어제나 그저께 보였을 수 있는 광고에만 묻는다', () => {
    const ran = (patch: Partial<AppAd>) => ranLately(ad(patch), NOW)
    expect([ran({}), ran({ ends_at: endOfKstDay('2026-10-27') }), ran({ status: 'ended', updated_at: '2026-10-29T01:00:00Z' }), ran({ status: 'paused', updated_at: '2026-10-28T01:00:00Z' })]).toEqual([true, true, true, true])
    expect([ran({ impressions: 0, clicks: 0 }), ran({ starts_at: startOfKstDay('2026-10-29') }), ran({ ends_at: endOfKstDay('2026-10-26') }), ran({ status: 'ended', updated_at: '2026-10-20T01:00:00Z' })]).toEqual([false, false, false, false])
  })
})

describe('화면에 적는 글', () => {
  it('열리는 곳은 짧게 적고, 아는 앱 화면은 이름으로 적는다', () => {
    expect([opensWord(ad({})), opensWord(ad({ link_url: null, app_path: '/pro' })), opensWord(ad({ link_url: null, app_path: '/reading/new' }))]).toEqual(['e.com/winter', 'Pro 안내', '/reading/new'])
    expect([aboutAd(ad({ headline: '겨울 특강' })), aboutAd(ad({})), aboutAd(ad({ advertiser_name: null, headline: '겨울 특강' }))]).toEqual(['겨울 특강', 'e.com/winter', 'e.com/winter'])
  })
  it('기간과 화면', () => {
    const span = (starts_at: string | null, ends_at: string | null) => spanOf(ad({ starts_at, ends_at }), NOW)
    expect([span(startOfKstDay('2026-10-01'), endOfKstDay('2026-11-05')), span(null, null), span(startOfKstDay('2026-10-30'), null), span(null, endOfKstDay('2026-11-05'))]).toEqual(['10월 1일 – 11월 5일', '끝나는 날 없음', '10월 30일부터', '11월 5일까지'])
    expect([slotsWord([]), slotsWord(['home_top', 'new_slot']), slotsWord(['home_top', 'profile_top', 'settings_top'])]).toEqual(['정하지 않았어요', '홈 위, new_slot', '홈 위, 프로필 위 밖에 1곳'])
  })
  it('얼마나 누르는지는 100번으로, 드물면 1,000번으로 센다', () => {
    expect([clickWord(9412, 356), clickWord(1000, 3), clickWord(100_000, 1), clickWord(10, 0), clickWord(0, 0)]).toEqual(['100번 보면 4번 눌러요', '1,000번 보면 3번 눌러요', '1,000번 보면 1번 눌러요', '아직 누른 사람이 없어요', '아직 누른 사람이 없어요'])
    expect([windowLabel(60), windowLabel(90), windowLabel(1440)]).toEqual(['1시간', '90분', '24시간'])
  })
  it('화면마다 나가는 광고', () => {
    const mine = { kind: 'DIRECT' as const, ad: ad({}), percent: 70 }, google = { kind: 'NETWORK' as const, ad: null, percent: 30 }, none = { kind: 'NONE' as const, ad: null, percent: 100 }
    expect([shareWord([mine, google]), shareWord([{ ...mine, percent: 100 }]), shareWord([google]), shareWord([none]), shareWord([])]).toEqual(['학원 70% · 구글 광고 30%', '학원', '구글 광고만 나와요', '꺼 두었어요', '꺼 두었어요'])
  })
  it('그림은 띠부터, 정렬은 순서부터', () => {
    expect(thumbOf(ad({}))).toBeNull()
    expect(thumbOf(ad({ image_banner_url: 'b', image_medium_rectangle_url: 'm' }))).toEqual({ url: 'b', size: 'BANNER' })
    expect(sortAds([ad({ id: '1', priority: 0 }), ad({ id: '2', priority: 5 }), ad({ id: '3', priority: 5, created_at: '2026-10-02T00:00:00+09:00' })]).map((row) => row.id)).toEqual(['3', '2', '1'])
  })
})

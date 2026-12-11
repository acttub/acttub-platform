import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { deriveSocial, instagramCadence, kstShort, adShortcodes } from './social'
import type { Snapshot } from './ops-data'

const empty: Snapshot = { generated_at: '2026-10-18T17:00:00+09:00', collector_version: '1', sections: {} }
const NOW = Date.parse('2026-10-18T17:30:00+09:00')

describe('마케팅 · 오가닉 채널', () => {
  it('수집기 구역이 없으면 출처를 없음으로 두고 빈 목록을 낸다', () => {
    const view = deriveSocial(empty, NOW)
    expect(view.sources).toEqual({ social: 'none', instagram: 'none' })
    expect(view.threads.posts).toEqual([])
    expect(view.instagram.posts).toEqual([])
    expect(view.accounts.map(a => a.platform)).toEqual(['threads', 'x', 'instagram'])
  })

  it('수집기 구역의 스레드·X 글과 지표를 읽는다', () => {
    const snap: Snapshot = {
      ...empty,
      sections: { social: { ok: true, error: null, data: {
        threads: { posts: [{ posted_at: '2026-10-17T09:00:00+09:00', head: '글 가', permalink: 'https://www.threads.com/p/1', metrics: { views: 12, likes: 3, replies: 1, reposts: 0, quotes: 0 } }] },
        x: { live_enabled: true, posts: [{ posted_at: '2026-10-17T10:00:00+09:00', head: '글 나', metrics: { impression_count: 40, like_count: 2 } }] },
      } } },
    }
    const view = deriveSocial(snap, NOW)
    expect(view.sources).toEqual({ social: 'live', instagram: 'none' })
    expect(view.threads.posts[0]).toMatchObject({ head: '글 가', views: 12, likes: 3, replies: 1, hasMetrics: true })
    expect(view.x.liveEnabled).toBe(true)
    expect(view.x.posts[0]).toMatchObject({ head: '글 나', views: 40, likes: 2, replies: null })
  })

  it('수집기 구역이 실패면 실패를 그대로 보인다', () => {
    const snap = { ...empty, sections: { social: { ok: false, error: '미연결', data: null } } }
    const view = deriveSocial(snap, NOW)
    expect(view.sources.social).toBe('live')
    expect(view.socialError).toBe('미연결')
    expect(view.threads.posts).toEqual([])
  })

  it('없는 지표는 0이 아니라 null(미확인)로 둔다', () => {
    const snap = { ...empty, sections: { social: { ok: true, error: null, data: { threads: { posts: [{ id: '1', posted_at: '2026-10-17T09:00:00+09:00', head: 'a' }] } } } } }
    const view = deriveSocial(snap, NOW)
    expect(view.threads.posts[0].hasMetrics).toBe(false)
    expect(view.threads.posts[0].views).toBeNull()
    expect(view.x.budget).toBeNull()
  })

  it('인스타 도달이 0인데 조회가 있으면 미확인으로 바꾸고, 광고 소재로 쓰인 게시물을 표시한다', () => {
    const snap: Snapshot = {
      ...empty,
      sections: {
        ads: { ok: true, error: null, data: { ads: [{ permalink: 'https://www.instagram.com/p/ABC123' }] } },
        instagram_organic: { ok: true, error: null, data: { posts: [
          { id: '1', posted_at: '2026-10-16T04:22:48+0000', type: 'CAROUSEL_ALBUM', product: 'FEED', permalink: 'https://www.instagram.com/p/ABC123/', likes: 2, insights: { views: 50, reach: 0 } },
          { id: '2', posted_at: '2026-10-07T09:57:00+0000', type: 'VIDEO', product: 'REELS', permalink: 'https://www.instagram.com/reel/ZZZ/', likes: 1, insights: { views: 0, reach: 0 } },
        ] } },
      },
    }
    const view = deriveSocial(snap, NOW)
    expect(view.instagram.posts[0].reach).toBeNull()
    expect(view.instagram.posts[0].usedInAds).toBe(true)
    expect(view.instagram.posts[1].reach).toBe(0)
    expect(view.instagram.posts[1].kind).toBe('릴스')
    expect(adShortcodes(snap).has('ABC123')).toBe(true)
  })

  it('게시 주기는 최근 7·30일 수와 간격 중앙값을 낸다', () => {
    const day = 86_400_000
    const cadence = instagramCadence([{ postedAt: NOW - day }, { postedAt: NOW - 3 * day }, { postedAt: NOW - 10 * day }, { postedAt: null }], NOW)
    expect(cadence.last7).toBe(2)
    expect(cadence.last30).toBe(3)
    expect(cadence.daysSinceLast).toBe(1)
    expect(cadence.medianGapDays).toBe(7)
    expect(cadence.weeks).toHaveLength(6)
  })

  it('시각은 KST로 보여 준다', () => {
    expect(kstShort('2026-10-17T00:35:14+0000')).toBe('10/17 09:35')
    expect(kstShort(null)).toBe('미확인')
  })

  it('광고 화면은 건드리지 않고, 마케팅 탭은 오가닉 화면으로 간다', () => {
    const layout = readFileSync(new URL('../layouts/Admin.astro', import.meta.url), 'utf8')
    expect(layout).toContain("href: '/ops/social', title: '마케팅'")
    const page = readFileSync(new URL('../pages/ops/social.astro', import.meta.url), 'utf8')
    expect(page).toContain('href="/ops/ads"')
    expect(page).not.toMatch(/sections\.ads\.data\.(spend|totals)/)
  })
})

import { describe, expect, it } from 'vitest'
import { derivePlay } from './play-store'

describe('derivePlay', () => {
  it('구역이 없으면 미연결로 그린다', () => {
    const view = derivePlay(undefined)
    expect(view.ok).toBe(false)
    expect(view.error).toBe('수집기가 아직 이 구역을 보내지 않는다')
    expect(view.store.days).toEqual([])
  })

  it('수집 실패 사유를 그대로 보인다', () => {
    const view = derivePlay({ ok: false, error: '서비스 계정에 Play 보고서 권한이 아직 없다', data: null })
    expect(view.ok).toBe(false)
    expect(view.error).toContain('Play 보고서 권한')
  })

  it('수집기 스키마를 읽고 빠진 필드는 null 로 둔다', () => {
    const view = derivePlay({
      ok: true,
      error: null,
      data: {
        fetched_at: '2026-09-23T14:00:00+09:00',
        store: {
          latest_date: '2026-09-16',
          d7: { visitors: 9, acquisitions: 3, conversion: 0.3333 },
          d28: { visitors: 58, acquisitions: 31, conversion: 0.5345 },
          days: [{ date: '2026-09-16', visitors: 1, acquisitions: 1 }, { visitors: 2 }],
          sources_28d: [{ source: 'Other', search_term: 'Other', visitors: 58, acquisitions: 31 }],
        },
        installs: { latest_date: '2026-09-08', d7: { installs: 7 } },
      },
    })
    expect(view.ok).toBe(true)
    expect(view.store.d28.conversion).toBe(0.5345)
    expect(view.store.days).toHaveLength(1)
    expect(view.store.sources[0].searchTerm).toBe('Other')
    expect(view.installs.d7).toEqual({ installs: 7, uninstalls: null })
    expect(view.installs.activeDevices).toBeNull()
  })
})

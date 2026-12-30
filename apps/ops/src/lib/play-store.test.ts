import { describe, expect, it } from 'vitest'
import { derivePlay } from './play-store'

describe('derivePlay', () => {
  it('구역이 없으면 미연결로 그린다', () => {
    expect(derivePlay(undefined).error).toBe('수집기가 아직 이 구역을 보내지 않는다')
  })

  it('수집 실패 사유를 그대로 보인다', () => {
    const view = derivePlay({ ok: false, error: '서비스 계정에 Play 보고서 권한이 아직 없다', data: null })
    expect(view.error).toContain('Play 보고서 권한')
  })

  it('수집기 스키마를 읽고 빠진 필드는 null 로 둔다', () => {
    const view = derivePlay({
      ok: true,
      error: null,
      data: {
        fetched_at: '2026-09-23T14:00:00+09:00',
        installs: { latest_date: '2026-09-08', d7: { installs: 7 } },
      },
    })
    expect(view).toEqual({ error: null, latestDate: '2026-09-08', installs7: 7 })
    expect(derivePlay({ ok: true, error: null, data: {} })).toEqual({ error: null, latestDate: null, installs7: null })
  })
})

import { describe, expect, it } from 'vitest'
import { row, snapshot } from '../test/snapshot'
import { deriveAlerts } from './alerts'

describe('alerts', () => {
  const now = new Date('2026-09-24T10:40:00+09:00').getTime()
  it('앱이 센 분석 실패가 서버 기록보다 많으면 경고한다', () => {
    const alerts = deriveAlerts(
      snapshot([row({})], { sections: { app: { ok: true, data: { analysis: { d7: { failed: 11 } } } } } }),
      [],
      now
    )
    expect(alerts[0]).toMatchObject({ level: 'bad', title: '앱 분석 실패 11건 · 서버 기록은 0건' })
  })
  it('수집이 45분 넘게 멈추면 경고한다', () => {
    const alerts = deriveAlerts(snapshot([]), [], new Date('2026-09-24T12:00:00+09:00').getTime())
    expect(alerts.map((alert) => alert.title)).toContain('수집이 멈췄다')
  })
  it('정상이면 비어 있다', () => {
    expect(deriveAlerts(snapshot([row({})]), [], now)).toEqual([])
  })
  it('바로 읽기가 실패해 백업 값을 보면 알린다', () => {
    const snap = snapshot([], { core: { live_error: '운영 API ops-core HTTP 404' } })
    const alerts = deriveAlerts(snap, [], new Date('2026-09-24T10:30:00+09:00').getTime())
    expect(alerts.map((alert) => alert.title)).toContain('운영 DB 바로 읽기 실패 · 백업 값을 보는 중')
  })
})

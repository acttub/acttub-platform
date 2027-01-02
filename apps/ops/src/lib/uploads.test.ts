import { expect, it } from 'vitest'
import { readUploads, whatNext, type UploadRow } from './uploads'
import type { Use } from './uses'

const upload = (id: string, created_at: string): UploadRow => ({ upload_intent_id: id, created_at, actor: '배우 a', is_team: false, platform: '앱', device: null, duration_ms: 1000 })
const use = (feature: Use['feature'], created_at: string) => ({ feature, created_at }) as Use

it('최근에 올린 것부터 주고, 원장이 없으면 빈 목록이 아니라 모르는 것이다', () => {
  expect(readUploads({ upload_only_rows: [upload('old', '2026-12-20T00:00:00Z'), upload('new', '2026-12-24T00:00:00Z')] })?.map((row) => row.upload_intent_id)).toEqual(['new', 'old'])
  expect([readUploads({}), readUploads(null)]).toEqual([null, null])
})
it('올린 뒤 처음으로 한 연습을 한국 날짜로 센다', () => {
  const uses = [use('challenge', '2026-12-28T00:00:00Z'), use('coaching', '2026-12-23T15:30:00Z'), use('reading', '2026-12-20T10:00:00Z')]
  expect(whatNext(upload('a', '2026-12-20T09:00:00Z'), { uses })).toBe('같은 날 리딩')
  expect(whatNext(upload('b', '2026-12-21T14:00:00Z'), { uses })).toBe('사흘 뒤 따로 코칭')
  expect(whatNext(upload('c', '2026-12-29T00:00:00Z'), { uses })).toBe('아무것도 하지 않음')
})

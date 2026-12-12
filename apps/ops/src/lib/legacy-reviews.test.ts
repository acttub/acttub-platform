import { describe, expect, it } from 'vitest'
import { deriveAppReviews, isAppReviewTest, type AppReviewItem } from './legacy-reviews'
import type { Snapshot } from './ops-data'
// 가상 응답만 사용한다.
const item = (over: Partial<AppReviewItem> = {}): AppReviewItem => ({ at: '2026-01-01T00:00:00Z', platform: 'ios', app_version: '0.0.5', screen: 'coach', text: '가상 의견', ...over })
const snap = (recent: unknown[] = [], total = recent.length): Snapshot => ({ generated_at: '2026-02-01T00:00:00Z', collector_version: 'test', sections: { review: { ok: true, error: null, data: { respondents: [{ at: '2026-12-01', texts: [{ text: '웹 가상 의견' }] }], app: { counts: { all: total }, recent } } } } })
describe('deriveAppReviews', () => {
  it('웹 설문을 섞지 않고 앱 출처 최신 2건만 표시한다', () => {
    const result = deriveAppReviews(snap([item(), item({ at: '2026-01-03T00:00:00Z' }), item({ at: '2026-01-02T00:00:00Z', platform: 'android' })]))
    expect(result.ok).toBe(true)
    expect(result.sourceTotal).toBe(3)
    expect(result.items.map(row => row.at)).toEqual(['2026-01-03T00:00:00Z', '2026-01-02T00:00:00Z'])
    expect(JSON.stringify(result)).not.toContain('웹 가상 의견')
  })
  it('명시적 테스트 제외 후 최신 2건을 고른다', () => {
    const result = deriveAppReviews(snap([item(), item({ at: '2026-01-04T00:00:00Z', app_version: 't' }), item({ at: '2026-01-03T00:00:00Z', text: 'smoke-0103 delete me' }), item({ at: '2026-01-02T00:00:00Z' })]))
    expect(result.sourceTotal).toBe(4)
    expect(result.excludedTests).toBe(2)
    expect(result.items).toHaveLength(2)
    expect(result.items[0].at).toBe('2026-01-02T00:00:00Z')
  })
  it('빈 본문과 부정 의견도 실제 응답 그대로 유지한다', () => {
    expect(deriveAppReviews(snap([item({ text: '' }), item({ text: '가상 의견: 도움이 안 됩니다' })])).items.map(row => row.text)).toEqual(['', '가상 의견: 도움이 안 됩니다'])
  })
  it('연락처와 식별자는 반환하지 않는다', () => {
    const result = deriveAppReviews(snap([{ ...item(), email: 'fake@example.test', user_id: 'fake-id' }]))
    expect(Object.keys(result.items[0])).toEqual(['at', 'platform', 'app_version', 'screen', 'text'])
  })
  it('0~1건도 정상 처리한다', () => {
    expect(deriveAppReviews(snap()).items).toEqual([])
    expect(deriveAppReviews(snap([item()])).items).toHaveLength(1)
  })
  it('앱 데이터 누락 시 웹 설문으로 대체하지 않는다', () => {
    const source = snap(); delete source.sections.review.data!.app
    expect(deriveAppReviews(source).ok).toBe(false)
  })
  it('수집 오류를 빈 목록과 구분한다', () => {
    const source = snap(); source.sections.review.ok = false
    expect(deriveAppReviews(source).ok).toBe(false)
  })
  it('잘못된 날짜, 웹 플랫폼, 본문 형식을 거부한다', () => {
    for (const bad of [{ at: 'bad-date' }, { platform: 'web' }, { text: 123 }]) expect(deriveAppReviews(snap([{ ...item(), ...bad }])).ok).toBe(false)
  })
  it('누적 건수와 최근 목록의 누락을 오류로 표시한다', () => {
    const source = snap(); source.sections.review.data!.app = { counts: { all: 4 } }
    expect(deriveAppReviews(source).ok).toBe(false)
    expect(deriveAppReviews(snap([], -1)).ok).toBe(false)
  })
  it('잘못된 수집 시각은 날짜 렌더 오류를 내지 않는다', () => {
    const source = snap(); source.generated_at = 'bad-date'
    expect(deriveAppReviews(source).collectedAt).toBeNull()
  })
})
describe('isAppReviewTest', () => {
  it('smoke 단어만 포함한 일반 의견은 제외하지 않는다', () => {
    expect(isAppReviewTest(item({ text: 'smoke 표현에 대한 가상 의견' }))).toBe(false)
  })
})

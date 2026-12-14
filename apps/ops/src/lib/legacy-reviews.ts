/** 기존 앱 한줄평 수집본. 웹 설문 respondents와 스토어 리뷰는 사용하지 않는다. */
import type { Snapshot } from './ops-data'

export type AppReviewItem = { at: string; platform: 'ios' | 'android'; app_version: string; screen: string; text: string }
export type AppReviewsView = {
  ok: boolean; error: string | null; collectedAt: string | null
  sourceTotal: number | null; excludedTests: number; items: AppReviewItem[]
}
/** 명시적 테스트만 제외하며 일반적인 부정 의견은 그대로 보존한다. */
export function isAppReviewTest(item: AppReviewItem): boolean {
  return item.app_version === 't' || /^smoke[-_\s].*delete me/i.test(item.text)
}
export function deriveAppReviews(snapshot: Snapshot): AppReviewsView {
  const collectedAt = Number.isFinite(Date.parse(snapshot.generated_at)) ? snapshot.generated_at : null
  const fail = (error: string): AppReviewsView => ({ ok: false, error, collectedAt, sourceTotal: null, excludedTests: 0, items: [] })
  const section = snapshot.sections?.review
  if (!section?.ok) return fail('앱 한줄평 수집 데이터를 읽지 못했습니다.')
  const app = section.data?.app
  if (!app || typeof app !== 'object') return fail('앱 한줄평이 수집본에 없습니다. 웹 설문으로 대체하지 않았습니다.')
  if (!Number.isInteger(app.counts?.all) || app.counts.all < 0 || !Array.isArray(app.recent)) {
    return fail('앱 한줄평 수집 형식이 올바르지 않습니다.')
  }
  const items: AppReviewItem[] = []
  for (const row of app.recent) {
    if (!row || typeof row.at !== 'string' || !Number.isFinite(Date.parse(row.at))
      || !['ios', 'android'].includes(row.platform) || typeof row.app_version !== 'string'
      || typeof row.screen !== 'string' || (row.text !== null && typeof row.text !== 'string')) {
      return fail('앱 한줄평 항목 형식이 올바르지 않습니다.')
    }
    // 허용 필드만 반환한다. 이름·연락처·원본 사용자 식별자는 표시하지 않는다.
    items.push({ at: row.at, platform: row.platform, app_version: row.app_version, screen: row.screen, text: row.text ?? '' })
  }
  return {
    ok: true, error: null, collectedAt, sourceTotal: app.counts.all,
    excludedTests: items.filter(isAppReviewTest).length,
    items: items.filter(item => !isAppReviewTest(item)).sort((a, b) => Date.parse(b.at) - Date.parse(a.at)).slice(0, 2),
  }
}

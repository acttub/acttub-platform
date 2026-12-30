/** 1.0 이전 앱의 한줄평 수집본. 웹 설문 respondents 와 스토어 리뷰는 쓰지 않는다. */
import { z } from 'astro/zod'
import type { Snapshot } from './ops-data'
import { count, time } from './schema'

const list = z.object({ counts: z.object({ all: count }), recent: z.array(z.unknown()) })
// 적은 칸만 남는다. 이름, 연락처, 원본 사용자 식별자는 화면으로 나가지 않는다.
const review = z.object({
  at: time, platform: z.enum(['ios', 'android']), app_version: z.string(), screen: z.string(), text: z.string().nullable().transform((text) => text ?? ''),
})
export type AppReviewItem = z.infer<typeof review>

/** 명시적 테스트만 제외하며 일반적인 부정 의견은 그대로 보존한다. */
export const isAppReviewTest = (item: AppReviewItem): boolean => item.app_version === 't' || /^smoke[-_\s].*delete me/i.test(item.text)

export function deriveAppReviews(snapshot: Snapshot) {
  const view = {
    ok: false, error: '', collectedAt: Number.isFinite(Date.parse(snapshot.generated_at)) ? snapshot.generated_at : null,
    sourceTotal: 0, excludedTests: 0, items: [] as AppReviewItem[],
  }
  const section = snapshot.sections?.review
  if (!section?.ok) return { ...view, error: '앱 한줄평 수집 데이터를 읽지 못했습니다.' }
  const app = section.data?.app
  if (!app || typeof app !== 'object') return { ...view, error: '앱 한줄평이 수집본에 없습니다. 웹 설문으로 대체하지 않았습니다.' }
  const collected = list.safeParse(app)
  if (!collected.success) return { ...view, error: '앱 한줄평 수집 형식이 올바르지 않습니다.' }
  const reviews = z.array(review).safeParse(collected.data.recent)
  if (!reviews.success) return { ...view, error: '앱 한줄평 항목 형식이 올바르지 않습니다.' }
  const real = reviews.data.filter((item) => !isAppReviewTest(item))
  return {
    ...view, ok: true, sourceTotal: collected.data.counts.all, excludedTests: reviews.data.length - real.length,
    items: real.sort((a, b) => Date.parse(b.at) - Date.parse(a.at)).slice(0, 2),
  }
}

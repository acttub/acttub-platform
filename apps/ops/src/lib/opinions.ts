/** 의견 화면의 줄. 앱에서 남긴 평가와 말, 두 스토어의 리뷰를 한 모양으로 맞춰 새것부터 늘어놓는다. */
import { feedbackHref, feedbackTitle, type FeedbackItem } from './feedback'
import { at, by } from './rows'
import type { readStoreReviews, StoreId } from './store-reviews'

export const SHOWS = { all: '모두', words: '글이 있는 것', note: '연습 노트', reading: '리딩', store: '스토어', bad: '아쉬웠다고 한 것' }
export type Show = keyof typeof SHOWS
type Store = Awaited<ReturnType<typeof readStoreReviews>>['sources'][number]
export const STORE_NAMES: Record<StoreId, string> = { app_store: 'App Store', google_play: 'Play 스토어' }

export type Opinion = {
  from: 'note' | 'reading' | 'leaving' | 'store'; icon: string; words: string | null; stars: string | null; title: string; where: string
  /** 앱에서 남겼으면 배우 가명, 스토어면 적힌 이름. 모르면 null 이다. */
  actor: string | null; name: string | null; at: string | null; href: string | null; bad: boolean
}
const KINDS = { note_rating: ['note', '연습 노트'], reading_rating: ['reading', '리딩'], exit_survey: ['leaving', '연습을 나가면서'] } as const
const STARS = ['', '별 하나', '별 둘', '별 셋', '별 넷', '별 다섯']

/** 말없이 닫은 설문은 의견이 아니라 뺀다. */
export const fromApp = (items: FeedbackItem[]): Opinion[] => items.filter((item) => item.status !== 'dismissed').map((item) => {
  const [from, where] = KINDS[item.kind], bad = item.rating === 'bad' || item.rating === 'not_helpful'
  return {
    from, where, bad, icon: !item.rating ? 'comment' : bad ? 'thumb-down' : 'thumb-up', words: item.body?.trim() || null, stars: null, title: feedbackTitle(item),
    actor: item.actor === '익명' ? null : item.actor.slice(-8), name: null, at: item.created_at, href: feedbackHref(item),
  }
})
export const fromStores = (stores: Store[]): Opinion[] => stores.flatMap(({ store, reviews }) => reviews.map((review) => ({
  from: 'store' as const, where: STORE_NAMES[store], icon: 'star', words: [review.title, review.text].filter(Boolean).join(' — ') || null, stars: STARS[review.rating], title: '', bad: review.rating <= 3,
  actor: null, name: review.author, at: review.createdAt, href: null,
})))

export const newestFirst = (rows: Opinion[]) => rows.toSorted(by((row) => -(at(row.at) || 0)))
export const shows = (show: Show) => (row: Opinion): boolean =>
  show === 'all' || (show === 'words' ? row.words !== null : show === 'bad' ? row.bad : row.from === show)

/** 그 평가를 남긴 사람 가운데 좋았다고 한 사람. 여러 번 남겼으면 마지막 것만 센다. */
export function liked(rows: Opinion[], from: Opinion['from']) {
  const last = new Map(newestFirst(rows.filter((row) => row.from === from)).toReversed().map((row, index) => [row.actor ?? index, row.bad]))
  return { all: last.size, good: [...last.values()].filter((bad) => !bad).length }
}

/** 두 스토어의 별점을 평가한 사람 수만큼 무겁게 더한 평균. 한 곳이라도 못 읽으면 모르는 것(null)이다. */
export function starAverage(stores: Store[]): number | null {
  if (stores.some((store) => store.status !== 'ok')) return null
  const rated = stores.flatMap(({ ratingSummary: own }) => (own?.average && own.ratingCount ? [[own.average, own.ratingCount]] : []))
  const count = rated.reduce((sum, [, each]) => sum + each, 0)
  return count ? rated.reduce((sum, [average, each]) => sum + average * each, 0) / count : null
}

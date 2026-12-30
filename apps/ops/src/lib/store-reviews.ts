/** 두 스토어의 공개 리뷰. 계정 없이 읽기만 한다. */
import gplay from 'google-play-scraper'
import { text as str } from './rows'

export type StoreId = 'app_store' | 'google_play'
export type StoreReview = {
  id: string; store: StoreId; rating: number; title: string | null; text: string; author: string | null
  createdAt: string | null; version: string | null; reply: { text: string; updatedAt: string | null } | null; url: string
}
type Collected = {
  reviews: StoreReview[]; hasMore: boolean
  /** 스토어가 스스로 밝힌 별점. 본문 없는 평가도 들어 있어 우리가 읽은 리뷰의 평균과 다르다. */
  ratingSummary: { average: number | null; ratingCount: number | null; reviewCount: number | null } | null
}

const APP_ID = '6793056855'
const PACKAGE = 'com.acttub.app'
const LIMIT = 200
const SUCCESS_TTL = 10 * 60_000
const ERROR_TTL = 60_000
const REQUEST_TIMEOUT = 5_000
const PLAY_URL = `https://play.google.com/store/apps/details?id=${PACKAGE}`
const STORES = {
  app_store: {
    label: '앱스토어 (iOS)', sourceUrl: `https://apps.apple.com/kr/app/acttub/id${APP_ID}`,
    scope: '대한민국 App Store 공개 RSS · 최신 최대 200개 · 최대 4페이지 · 개발자 답변은 RSS에서 제공하지 않음',
  },
  google_play: {
    label: '구글플레이 (Android)', sourceUrl: `${PLAY_URL}&hl=ko&gl=KR`,
    scope: '대한민국·한국어 공개 조회 · 최신 최대 200개 · 최대 2페이지 · 콘솔 전체 기록과 다를 수 있음',
  },
}

const count = (value: unknown) => (Number.isInteger(value) && Number(value) >= 0 ? Number(value) : null)
const average = (value: unknown) => (typeof value === 'number' && value >= 0 && value <= 5 ? value : null)
function date(value: unknown): string | null {
  const at = typeof value === 'string' || value instanceof Date ? new Date(value) : null
  return at && !Number.isNaN(at.getTime()) ? at.toISOString() : null
}

/** 두 스토어가 함께 쓰는 검사. id 나 별점(1~5 정수)이 이상하면 응답 모양이 바뀐 것이라 0점으로 보이지 않게 던진다. */
function review(store: StoreId, id: string | null, score: unknown, row: Omit<StoreReview, 'id' | 'store' | 'rating' | 'text'> & { text: string | null }): StoreReview {
  const rating = typeof score === 'number' ? score : Number(str(score) ?? NaN)
  if (!id || !Number.isInteger(rating) || rating < 1 || rating > 5) throw new Error(`invalid ${store} review`)
  return { id, store, rating, ...row, text: row.text ?? '' }
}
export const parseAppleReview = (row: any): StoreReview => review('app_store', str(row?.id?.label), str(row?.['im:rating']?.label), {
  title: str(row?.title?.label), text: str(row?.content?.label), author: str(row?.author?.name?.label), createdAt: date(row?.updated?.label),
  version: str(row?.['im:version']?.label), reply: null, url: STORES.app_store.sourceUrl,
})
export function parsePlayReview(row: any): StoreReview {
  const reply = str(row?.replyText)
  return review('google_play', str(row?.id), row?.score, {
    title: str(row?.title), text: str(row?.text), author: str(row?.userName), createdAt: date(row?.date), version: str(row?.version),
    reply: reply ? { text: reply, updatedAt: date(row.replyDate) } : null, url: `${PLAY_URL}&reviewId=${encodeURIComponent(str(row?.id) ?? '')}`,
  })
}
/** 겹친 리뷰를 빼고 최신순으로 200개까지. */
function collected(rows: StoreReview[], more: boolean, ratingSummary: Collected['ratingSummary']): Collected {
  const reviews = [...new Map(rows.map((row) => [row.id, row])).values()].sort((a, b) => (b.createdAt ?? '').localeCompare(a.createdAt ?? ''))
  return { reviews: reviews.slice(0, LIMIT), hasMore: more || reviews.length > LIMIT, ratingSummary }
}

type Dependencies = { fetch: typeof fetch; playApp: (options: any) => Promise<any>; playReviews: (options: any) => Promise<any>; now: () => number }
// The package's declaration types the constants object as an enum value; runtime exposes NEWEST.
const newestSort = (gplay.sort as unknown as { NEWEST: number }).NEWEST
const playOptions = { appId: PACKAGE, lang: 'ko', country: 'kr', requestOptions: { timeout: { request: REQUEST_TIMEOUT }, retry: { limit: 0 } } }

/** 스토어마다 따로 읽고 따로 기억한다. 한쪽이 실패해도 다른 쪽은 보이고, 동시에 온 요청은 한 번만 나간다. */
export function createStoreReviewsReader(deps: Dependencies) {
  async function json(path: string): Promise<any> {
    const response = await deps.fetch(`https://itunes.apple.com/${path}`, { signal: AbortSignal.timeout(REQUEST_TIMEOUT), headers: { Accept: 'application/json' }, credentials: 'omit' })
    if (!response.ok) throw new Error(`store HTTP ${response.status}`)
    return response.json()
  }
  async function apple() {
    const app = (await json(`lookup?id=${APP_ID}&country=kr`))?.results?.find((row: any) => String(row.trackId) === APP_ID && row.bundleId === PACKAGE)
    if (!app) throw new Error('Apple app identity unavailable')
    const rows: StoreReview[] = []
    let more = false
    // 다음 쪽은 피드가 준 주소를 따라가지 않고 정해진 주소로만 읽는다.
    for (let page = 1; page <= 4; page++) {
      const feed = (await json(`kr/rss/customerreviews/page=${page}/id=${APP_ID}/sortby=mostrecent/json`))?.feed
      const href = (rel: string) => str(feed.link.find((link: any) => link?.attributes?.rel === rel)?.attributes.href)
      if (!Array.isArray(feed?.link) || !href('self')?.includes(`/id=${APP_ID}/`)) throw new Error('unexpected Apple feed')
      // 옛 피드는 첫 줄에 리뷰가 아닌 앱 정보를 준다.
      rows.push(...(feed.entry === undefined ? [] : [feed.entry].flat()).filter((row) => !row?.['im:name'] || row['im:rating']).map(parseAppleReview))
      more = href('next') !== null
      if (!more || rows.length >= LIMIT) break
    }
    return collected(rows, more, { average: average(app.averageUserRating), ratingCount: count(app.userRatingCount), reviewCount: null })
  }
  async function play() {
    const app = await deps.playApp(playOptions)
    if (app?.appId !== PACKAGE) throw new Error('Play app identity unavailable')
    const rows: StoreReview[] = []
    let token: string | null = null
    for (let page = 0; page < 2; page++) {
      const result: any = await deps.playReviews({ ...playOptions, sort: newestSort, num: LIMIT, paginate: true, ...(token && { nextPaginationToken: token }) })
      if (!Array.isArray(result?.data)) throw new Error('invalid Play reviews')
      rows.push(...result.data.map(parsePlayReview))
      const next = str(result.nextPaginationToken)
      const done = !next || rows.length >= LIMIT
      if (!done && (next === token || !result.data.length)) throw new Error('Play pagination did not advance')
      token = next
      if (done) break
    }
    return collected(rows, token !== null, { average: average(app.score), ratingCount: count(app.ratings), reviewCount: count(app.reviews) })
  }
  async function read(store: StoreId) {
    const found = await (store === 'app_store' ? apple() : play()).catch(() => null)
    return {
      store, ...STORES[store], fetchedAt: new Date(deps.now()).toISOString(),
      error: found ? null : '스토어 응답을 읽지 못했습니다. 연결 제한이나 공개 응답 형식 변경일 수 있으며, 리뷰가 없다는 뜻은 아닙니다.',
      status: found ? 'ok' as const : 'error' as const, ...(found ?? { reviews: [], hasMore: false, ratingSummary: null }),
    }
  }
  const cache = new Map<StoreId, { until: number; result: ReturnType<typeof read> }>()
  function source(store: StoreId) {
    const kept = cache.get(store)
    if (kept && kept.until > deps.now()) return kept.result
    // 읽는 동안에는 기한이 없다. 그 사이 온 요청은 같은 결과를 기다린다.
    const entry = { until: Infinity, result: read(store) }
    cache.set(store, entry)
    void entry.result.then(({ status }) => { entry.until = deps.now() + (status === 'ok' ? SUCCESS_TTL : ERROR_TTL) })
    return entry.result
  }
  return async () => ({ sources: await Promise.all([source('app_store'), source('google_play')]) })
}
export const readStoreReviews = createStoreReviewsReader({
  fetch: globalThis.fetch, playApp: (options) => gplay.app(options), playReviews: (options) => gplay.reviews(options), now: Date.now,
})

export const stars = (rating: number) => '★'.repeat(Math.round(rating)) + '☆'.repeat(5 - Math.round(rating))

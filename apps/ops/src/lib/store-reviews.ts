/** Public store data only. No account credentials, writes, or collector changes. */
import gplay from 'google-play-scraper'

export type StoreId = 'app_store' | 'google_play'
export interface StoreReview {
  id: string; store: StoreId; rating: number; title: string | null; text: string
  author: string | null; createdAt: string | null; version: string | null
  reply: { text: string; updatedAt: string | null } | null; url: string
}
export interface StoreReviewSource {
  store: StoreId; label: string; status: 'ok' | 'error'; fetchedAt: string
  error: string | null; reviews: StoreReview[]; hasMore: boolean; scope: string; sourceUrl: string
  ratingSummary: { average: number | null; ratingCount: number | null; reviewCount: number | null } | null
}
export interface StoreReviewsResult { sources: StoreReviewSource[]; generatedAt: string }

const APP_ID = '6793056855'
const PACKAGE = 'com.acttub.app'
const LIMIT = 200
const SUCCESS_TTL = 10 * 60_000
const ERROR_TTL = 60_000
const REQUEST_TIMEOUT = 5_000
const APPLE_URL = 'https://apps.apple.com/kr/app/acttub/id' + APP_ID
const PLAY_URL = 'https://play.google.com/store/apps/details?id=' + PACKAGE + '&hl=ko&gl=KR'
const configs = {
  app_store: { label: 'App Store', sourceUrl: APPLE_URL, scope: '대한민국 App Store 공개 RSS · 최신 최대 200개 · 최대 4페이지 · 개발자 답변은 RSS에서 제공하지 않음' },
  google_play: { label: 'Google Play', sourceUrl: PLAY_URL, scope: '대한민국·한국어 공개 조회 · 최신 최대 200개 · 최대 2페이지 · 콘솔 전체 기록과 다를 수 있음' },
}
type Obj = Record<string, any>
const object = (v: unknown): Obj => v !== null && typeof v === 'object' && !Array.isArray(v) ? v as Obj : {}
const str = (v: unknown): string | null => typeof v === 'string' && v.trim() ? v.trim() : null
const label = (v: unknown) => str(object(v).label)
const count = (v: unknown) => typeof v === 'number' && Number.isInteger(v) && v >= 0 ? v : null
const average = (v: unknown) => typeof v === 'number' && Number.isFinite(v) && v >= 0 && v <= 5 ? v : null
const date = (v: unknown): string | null => {
  if (!(v instanceof Date) && typeof v !== 'string') return null
  const parsed = new Date(v)
  return Number.isNaN(parsed.getTime()) ? null : parsed.toISOString()
}
function rating(v: unknown): number {
  const n = typeof v === 'number' ? v : typeof v === 'string' && v.trim() ? Number(v) : NaN
  if (!Number.isInteger(n) || n < 1 || n > 5) throw new Error('invalid review rating')
  return n
}
function uniqueSorted(rows: StoreReview[]) {
  return [...new Map(rows.map(r => [r.id, r])).values()].sort((a, b) => (b.createdAt ?? '').localeCompare(a.createdAt ?? ''))
}
export function parseAppleReview(value: unknown): StoreReview {
  const r = object(value)
  const id = label(r.id)
  if (!id) throw new Error('invalid Apple review id')
  return { id, store: 'app_store', rating: rating(label(r['im:rating'])), title: label(r.title),
    text: label(r.content) ?? '', author: label(object(r.author).name), createdAt: date(label(r.updated)),
    version: label(r['im:version']), reply: null, url: APPLE_URL }
}
export function parsePlayReview(value: unknown): StoreReview {
  const r = object(value)
  const id = str(r.id)
  if (!id) throw new Error('invalid Play review id')
  const replyText = str(r.replyText)
  return { id, store: 'google_play', rating: rating(r.score), title: str(r.title), text: str(r.text) ?? '',
    author: str(r.userName), createdAt: date(r.date), version: str(r.version),
    reply: replyText ? { text: replyText, updatedAt: date(r.replyDate) } : null,
    url: 'https://play.google.com/store/apps/details?id=' + PACKAGE + '&reviewId=' + encodeURIComponent(id) }
}
interface Dependencies {
  fetch: typeof fetch
  playApp: (options: any) => Promise<any>
  playReviews: (options: any) => Promise<any>
  now: () => number
}
// The package's declaration types the constants object as an enum value; runtime exposes NEWEST.
const newestSort = (gplay.sort as unknown as { NEWEST: number }).NEWEST
const playOptions = { appId: PACKAGE, lang: 'ko', country: 'kr', requestOptions: { timeout: { request: REQUEST_TIMEOUT }, retry: { limit: 0 } } }

/** Separate per-store TTLs and in-flight coalescing, including explicit failed collection states. */
export function createStoreReviewsReader(deps: Dependencies) {
  const cache = new Map<StoreId, { expires: number; result: StoreReviewSource }>()
  const pending = new Map<StoreId, Promise<StoreReviewSource>>()
  async function json(url: string): Promise<Obj> {
    const response = await deps.fetch(url, { signal: AbortSignal.timeout(REQUEST_TIMEOUT), headers: { Accept: 'application/json' }, credentials: 'omit' })
    if (!response.ok) throw new Error('store HTTP ' + response.status)
    return object(await response.json())
  }
  async function apple() {
    const metadata = await json('https://itunes.apple.com/lookup?id=' + APP_ID + '&country=kr')
    const app = Array.isArray(metadata.results) ? metadata.results.find((r: Obj) => String(r.trackId) === APP_ID && r.bundleId === PACKAGE) : undefined
    if (!app) throw new Error('Apple app identity unavailable')
    const rows: StoreReview[] = []
    let hasMore = false
    for (let page = 1; page <= 4; page++) {
      const body = await json('https://itunes.apple.com/kr/rss/customerreviews/page=' + page + '/id=' + APP_ID + '/sortby=mostrecent/json')
      if (!body.feed || !Array.isArray(body.feed.link)) throw new Error('invalid Apple feed')
      const feed = object(body.feed)
      const self = feed.link.find((l: Obj) => object(l.attributes).rel === 'self')
      if (!str(object(self?.attributes).href)?.includes('/id=' + APP_ID + '/')) throw new Error('unexpected Apple feed')
      const entries = feed.entry === undefined ? [] : Array.isArray(feed.entry) ? feed.entry : [feed.entry]
      for (const raw of entries) {
        const entry = object(raw)
        if (entry['im:name'] && !entry['im:rating']) continue // Legacy application metadata entry, not a review.
        rows.push(parseAppleReview(entry))
      }
      hasMore = feed.link.some((l: Obj) => object(l.attributes).rel === 'next' && !!str(object(l.attributes).href))
      if (!hasMore || rows.length >= LIMIT) break
    }
    const reviews = uniqueSorted(rows)
    return { reviews: reviews.slice(0, LIMIT), hasMore: hasMore || reviews.length > LIMIT,
      ratingSummary: { average: average(app.averageUserRating), ratingCount: count(app.userRatingCount), reviewCount: null } }
  }
  async function play() {
    const app = await deps.playApp(playOptions)
    if (app?.appId !== PACKAGE) throw new Error('Play app identity unavailable')
    const rows: StoreReview[] = []
    let token: string | undefined
    let hasMore = false
    for (let page = 0; page < 2; page++) {
      const result = await deps.playReviews({ ...playOptions, sort: newestSort, num: LIMIT, paginate: true, ...(token ? { nextPaginationToken: token } : {}) })
      if (!Array.isArray(result?.data)) throw new Error('invalid Play reviews')
      rows.push(...result.data.map(parsePlayReview))
      const next = str(result.nextPaginationToken)
      hasMore = !!next
      if (!next || rows.length >= LIMIT) break
      if (next === token || !result.data.length) throw new Error('Play pagination did not advance')
      token = next
    }
    const reviews = uniqueSorted(rows)
    return { reviews: reviews.slice(0, LIMIT), hasMore: hasMore || reviews.length > LIMIT,
      ratingSummary: { average: average(app.score), ratingCount: count(app.ratings), reviewCount: count(app.reviews) } }
  }
  async function source(store: StoreId): Promise<StoreReviewSource> {
    const cached = cache.get(store)
    if (cached && cached.expires > deps.now()) return cached.result
    const existing = pending.get(store)
    if (existing) return existing
    const operation = (async () => {
      let result: StoreReviewSource
      try {
        const data = await (store === 'app_store' ? apple() : play())
        result = { store, ...configs[store], status: 'ok', error: null, fetchedAt: new Date(deps.now()).toISOString(), ...data }
      } catch {
        result = { store, ...configs[store], status: 'error', fetchedAt: new Date(deps.now()).toISOString(),
          error: '스토어 응답을 읽지 못했습니다. 연결 제한이나 공개 응답 형식 변경일 수 있으며, 리뷰가 없다는 뜻은 아닙니다.',
          reviews: [], hasMore: false, ratingSummary: null }
      }
      cache.set(store, { result, expires: deps.now() + (result.status === 'ok' ? SUCCESS_TTL : ERROR_TTL) })
      return result
    })()
    pending.set(store, operation)
    try { return await operation } finally { pending.delete(store) }
  }
  return async (): Promise<StoreReviewsResult> => ({
    sources: await Promise.all([source('app_store'), source('google_play')]),
    generatedAt: new Date(deps.now()).toISOString(),
  })
}
export const readStoreReviews = createStoreReviewsReader({ fetch: globalThis.fetch,
  playApp: (opts) => gplay.app(opts), playReviews: (opts) => gplay.reviews(opts), now: Date.now })

/** 화면 표시용: 리뷰 시각(KST). */
export const reviewDate = (value: string | null) => {
  if (!value || !Number.isFinite(Date.parse(value))) return '알 수 없음'
  return new Intl.DateTimeFormat('ko-KR', {
    timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false,
  }).format(new Date(value))
}

export const stars = (rating: number) => {
  const n = Math.max(0, Math.min(5, Math.round(rating)))
  return '★'.repeat(n) + '☆'.repeat(5 - n)
}

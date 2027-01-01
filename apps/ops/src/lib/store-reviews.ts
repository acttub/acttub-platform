/** 두 스토어의 공개 리뷰. 계정 없이 읽기만 한다. */
import { z } from 'astro/zod'
import gplay from 'google-play-scraper'
import { text as str } from './rows'

export type StoreId = 'app_store' | 'google_play'
type StoreReview = z.output<typeof appleReview | typeof playReview>
/** 스토어가 스스로 밝힌 별점. 본문 없는 평가도 들어 있어 우리가 읽은 리뷰의 평균과 다르다. */
type RatingSummary = { average: number | null; ratingCount: number | null }

const APP_ID = '6793056855'
const PACKAGE = 'com.acttub.app'
const LIMIT = 200
const SUCCESS_TTL = 10 * 60_000
const ERROR_TTL = 60_000
const REQUEST_TIMEOUT = 5_000

const count = z.number().nonnegative().refine(Number.isInteger).nullable().catch(null).parse
const average = z.number().min(0).max(5).nullable().catch(null).parse
const date = z.union([z.string(), z.date()]).pipe(z.coerce.date()).transform(at => at.toISOString()).nullable().catch(null)
/** 두 스토어가 함께 쓰는 검사. id 나 별점이 이상하면 응답 모양이 바뀐 것이라 0점으로 보이지 않게 던진다. 나머지 칸은 비운다. */
const id = z.string().trim().min(1)
const rating = z.int().min(1).max(5)
const text = z.transform(str)
const label = z.object({ label: text }).transform(row => row.label).catch(null)

const appleReview = z.object({
  id: z.object({ label: id }), 'im:rating': z.object({ label: z.string().transform(Number).pipe(rating) }),
  title: label, content: label, author: z.object({ name: label }).nullable().catch(null), updated: z.object({ label: date }).nullable().catch(null),
}).transform(row => ({
  id: row.id.label, rating: row['im:rating'].label, title: row.title, text: row.content ?? '', author: row.author?.name ?? null, createdAt: row.updated?.label ?? null,
}))

const playReview = z.object({
  id, score: z.union([z.number(), z.string()]).transform(Number).pipe(rating), title: text, text, userName: text, date,
}).transform(row => ({ id: row.id, rating: row.score, title: row.title, text: row.text ?? '', author: row.userName, createdAt: row.date }))
const playPage = z.object({ data: z.array(playReview), nextPaginationToken: text })

/** 겹친 리뷰를 빼고 최신순으로 200개까지. */
const collected = (rows: StoreReview[], ratingSummary: RatingSummary) => ({
  reviews: [...new Map(rows.map((row) => [row.id, row])).values()].sort((a, b) => (b.createdAt ?? '').localeCompare(a.createdAt ?? '')).slice(0, LIMIT), ratingSummary,
})

type Dependencies = { fetch: typeof fetch; playApp: (options: any) => Promise<any>; playReviews: (options: any) => Promise<unknown>; now: () => number }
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
    // 다음 쪽은 피드가 준 주소를 따라가지 않고 정해진 주소로만 읽는다.
    for (let page = 1; page <= 4; page++) {
      const feed = (await json(`kr/rss/customerreviews/page=${page}/id=${APP_ID}/sortby=mostrecent/json`))?.feed
      const href = (rel: string) => str(feed.link.find((link: any) => link?.attributes?.rel === rel)?.attributes.href)
      if (!Array.isArray(feed?.link) || !href('self')?.includes(`/id=${APP_ID}/`)) throw new Error('unexpected Apple feed')
      // 옛 피드는 첫 줄에 리뷰가 아닌 앱 정보를 준다.
      rows.push(...(feed.entry === undefined ? [] : [feed.entry].flat()).filter((row) => !row?.['im:name'] || row['im:rating']).map(row => appleReview.parse(row)))
      if (href('next') === null || rows.length >= LIMIT) break
    }
    return collected(rows, { average: average(app.averageUserRating), ratingCount: count(app.userRatingCount) })
  }
  async function play() {
    const app = await deps.playApp(playOptions)
    if (app?.appId !== PACKAGE) throw new Error('Play app identity unavailable')
    const rows: StoreReview[] = []
    let token: string | null = null
    for (let page = 0; page < 2; page++) {
      const { data, nextPaginationToken: next } = playPage.parse(await deps.playReviews({
        ...playOptions, sort: newestSort, num: LIMIT, paginate: true, ...(token && { nextPaginationToken: token }),
      }))
      rows.push(...data)
      if (!next || rows.length >= LIMIT) break
      if (next === token || !data.length) throw new Error('Play pagination did not advance')
      token = next
    }
    return collected(rows, { average: average(app.score), ratingCount: count(app.ratings) })
  }
  async function read(store: StoreId) {
    const found = await (store === 'app_store' ? apple() : play()).catch(() => null)
    return { store, fetchedAt: new Date(deps.now()).toISOString(), status: found ? 'ok' as const : 'error' as const, ...(found ?? { reviews: [], ratingSummary: null }) }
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

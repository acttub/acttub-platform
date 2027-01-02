import { describe, expect, it, vi } from 'vitest'
import { createStoreReviewsReader } from './store-reviews'

const app = { trackId: 6793056855, bundleId: 'com.acttub.app', averageUserRating: 5, userRatingCount: 2 }
const appleRow = (id = 'one') => ({ id: { label: id }, 'im:rating': { label: '5' }, title: { label: '제목' }, content: { label: '<script>alert(1)</script> 원문' }, author: { name: { label: '작성자' } }, updated: { label: '2026-10-03T12:00:00+09:00' } })
const playRow = (id = 'one') => ({ id, score: 4, text: '리뷰 원문', userName: '작성자', date: new Date('2026-08-14T07:01:09Z') })
const feed = (entries: unknown | undefined = undefined, next = '') => ({ feed: {
  ...(entries === undefined ? {} : { entry: entries }),
  link: [{ attributes: { rel: 'self', href: 'https://itunes.apple.com/kr/rss/customerreviews/page=1/id=6793056855/sortby=mostrecent/json' } }, { attributes: { rel: 'next', href: next } }],
} })
function fixture() {
  let now = Date.parse('2026-10-04T05:00:00Z')
  const fetchMock = vi.fn(async (url: string) => Response.json(url.includes('/lookup?') ? { results: [app] } : feed()))
  const playApp = vi.fn(async () => ({ appId: 'com.acttub.app' }))
  const playReviews = vi.fn(async (_opts?: any): Promise<any> => ({ data: [playRow()], nextPaginationToken: null }))
  const read = createStoreReviewsReader({ fetch: fetchMock as unknown as typeof fetch, playApp, playReviews, now: () => now })
  const apple = (reply: unknown) => fetchMock.mockImplementation(async url => Response.json(url.includes('/lookup?') ? { results: [app] } : reply))
  return { read, apple, fetchMock, playApp, playReviews, advance: (ms: number) => { now += ms } }
}

describe('공개 스토어 리뷰', () => {
  it('별점 평가 2개와 본문 리뷰 0개를 혼동하지 않는다', async () => {
    const { sources } = await fixture().read()
    expect(sources[0]).toMatchObject({ status: 'ok', reviews: [], ratingSummary: { average: 5, ratingCount: 2 } })
    expect(sources[1]).toMatchObject({ status: 'ok', reviews: [{ id: 'one', rating: 4, text: '리뷰 원문', author: '작성자', createdAt: '2026-08-14T07:01:09.000Z' }], ratingSummary: { average: null, ratingCount: null } })
  })
  it('본문을 HTML로 바꾸지 않고, 겹친 리뷰와 앱 정보 줄은 뺀다', async () => {
    const f = fixture(); f.apple(feed([{ 'im:name': { label: 'Acttub' } }, appleRow(), appleRow()]))
    expect((await f.read()).sources[0].reviews).toEqual([{ id: 'one', rating: 5, title: '제목', text: '<script>alert(1)</script> 원문', author: '작성자', createdAt: '2026-10-03T03:00:00.000Z' }])
  })
  it('날짜와 이름이 없거나 못 읽으면 추정하지 않는다. 별점은 숫자와 글 모두 읽는다', async () => {
    const f = fixture(); f.playReviews.mockResolvedValue({ data: [{ id: 'a', score: 1, date: 'not a date' }, { id: 'b', score: ' 5 ' }] })
    expect((await f.read()).sources[1].reviews).toMatchObject([{ rating: 1, createdAt: null, author: null, text: '' }, { rating: 5 }])
  })
  it('애플이 한 줄만 줘도 읽는다', async () => {
    const f = fixture(); f.apple(feed({ id: { label: ' one ' }, 'im:rating': { label: ' 5 ' }, content: false }))
    expect((await f.read()).sources[0].reviews).toMatchObject([{ id: 'one', rating: 5, text: '' }])
  })
  it.each([0, 6, true, null, '', 'oops', 2.5])('별점이 %s면 응답이 바뀐 것이라 0개로 숨기지 않고 못 읽은 것으로 둔다', async (score) => {
    const f = fixture(); f.playReviews.mockResolvedValue({ data: [{ id: 'x', score }] })
    expect((await f.read()).sources[1].status).toBe('error')
  })
  it('한 스토어 실패가 다른 스토어 리뷰를 가리지 않는다', async () => {
    const f = fixture(); f.fetchMock.mockRejectedValue(new Error('끊김'))
    const { sources } = await f.read()
    expect(sources[0]).toMatchObject({ status: 'error', ratingSummary: null, reviews: [] })
    expect(sources[1].status).toBe('ok')
  })
  it('응답 모양이 바뀌었으면 리뷰가 없다고 하지 않는다', async () => {
    const f = fixture(); f.playReviews.mockResolvedValue({ unexpected: [] }); f.apple({ feed: {} })
    expect((await f.read()).sources.map(({ status }) => status)).toEqual(['error', 'error'])
  })
  it('다른 앱의 답은 받지 않는다', async () => {
    const other = feed(); other.feed.link[0].attributes.href = '/id=123/'
    const f = fixture(); f.apple(other); f.playApp.mockResolvedValue({ appId: 'com.other' })
    expect((await f.read()).sources.map(({ status }) => status)).toEqual(['error', 'error'])
    const g = fixture(); g.fetchMock.mockResolvedValue(Response.json({ results: [] }))
    expect((await g.read()).sources[0].status).toBe('error')
  })
  it('성공 응답은 10분 동안 다시 쓰고 동시에 오는 요청도 합친다', async () => {
    const f = fixture(); await Promise.all([f.read(), f.read(), f.read()])
    expect(f.playReviews).toHaveBeenCalledTimes(1)
    expect(f.fetchMock).toHaveBeenCalledTimes(2)
    await f.read(); expect(f.playReviews).toHaveBeenCalledTimes(1)
    f.advance(600_001); await f.read(); expect(f.playReviews).toHaveBeenCalledTimes(2)
  })
  it('실패는 1분 뒤 다시 읽고 멀쩡한 스토어의 것은 그대로 쓴다', async () => {
    const f = fixture(); f.playReviews.mockRejectedValueOnce(new Error('timeout'))
    expect((await f.read()).sources[1].status).toBe('error')
    await f.read(); expect(f.playReviews).toHaveBeenCalledTimes(1)
    f.advance(60_001)
    expect((await f.read()).sources[1].status).toBe('ok')
    expect(f.playReviews).toHaveBeenCalledTimes(2); expect(f.fetchMock).toHaveBeenCalledTimes(2)
  })
  it('Play는 두 쪽, 200개까지만 읽는다', async () => {
    const f = fixture(), page = (name: string) => Array.from({ length: 150 }, (_, i) => playRow(name + i))
    f.playReviews.mockResolvedValueOnce({ data: page('a'), nextPaginationToken: 'next' }).mockResolvedValueOnce({ data: page('b'), nextPaginationToken: 'more' })
    expect((await f.read()).sources[1].reviews).toHaveLength(200)
    expect(f.playReviews).toHaveBeenCalledTimes(2)
    expect(f.playReviews.mock.calls[1][0]).toMatchObject({ nextPaginationToken: 'next', paginate: true, country: 'kr', lang: 'ko' })
  })
  it('같은 쪽이 되풀이되면 따라가지 않는다', async () => {
    const f = fixture(); f.playReviews.mockResolvedValue({ data: [playRow()], nextPaginationToken: 'same' })
    expect((await f.read()).sources[1].status).toBe('error'); expect(f.playReviews).toHaveBeenCalledTimes(2)
  })
  it('피드가 준 다음 주소를 따라가지 않고 애플의 정해진 주소만 읽는다', async () => {
    const f = fixture(); f.apple(feed([appleRow()], 'https://attacker.invalid/secret'))
    await f.read()
    expect(f.fetchMock).toHaveBeenCalledTimes(5)
    expect(f.fetchMock.mock.calls.every(([url]) => url.startsWith('https://itunes.apple.com/'))).toBe(true)
  })
})

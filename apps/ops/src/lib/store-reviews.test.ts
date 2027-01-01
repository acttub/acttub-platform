import { describe, expect, it, vi } from 'vitest'
import { createStoreReviewsReader, parseAppleReview, parsePlayReview } from './store-reviews'

const app = { trackId: 6793056855, bundleId: 'com.acttub.app', averageUserRating: 5, userRatingCount: 2 }
const appleRow = (id = 'one') => ({ id: { label: id }, 'im:rating': { label: '5' }, title: { label: '제목' }, content: { label: '<script>alert(1)</script> 원문' }, author: { name: { label: '작성자' } }, updated: { label: '2026-10-03T12:00:00+09:00' }, 'im:version': { label: '0.1.2' } })
const playRow = (id = 'one') => ({ id, score: 4, text: '리뷰 원문', userName: '작성자', version: '0.0.3', date: new Date('2026-08-14T07:01:09Z'), replyText: '개발자 답변', replyDate: new Date('2026-09-18T06:57:59Z'), url: 'javascript:alert(1)' })
const feed = (entries: unknown | undefined = undefined, next = '') => ({ feed: {
  ...(entries === undefined ? {} : { entry: entries }),
  link: [{ attributes: { rel: 'self', href: 'https://itunes.apple.com/kr/rss/customerreviews/page=1/id=6793056855/sortby=mostrecent/json' } }, { attributes: { rel: 'next', href: next } }],
} })
function fixture() {
  let now = Date.parse('2026-10-04T05:00:00Z')
  const fetchMock = vi.fn(async (url: string) => new Response(JSON.stringify(url.includes('/lookup?') ? { results: [app] } : feed())))
  const playApp = vi.fn(async () => ({ appId: 'com.acttub.app' }))
  const playReviews = vi.fn(async (_opts?: any): Promise<any> => ({ data: [playRow()], nextPaginationToken: null }))
  const read = createStoreReviewsReader({ fetch: fetchMock as unknown as typeof fetch, playApp, playReviews, now: () => now })
  return { read, fetchMock, playApp, playReviews, advance: (ms: number) => { now += ms } }
}

describe('공개 스토어 리뷰', () => {
  it('단일 Apple 행과 공백을 허용하고 잘못된 Play id는 그쪽만 실패한다', async () => {
    const f = fixture()
    const entry = { id: { label: ' one ' }, 'im:rating': { label: ' 5 ' }, content: false }
    f.fetchMock.mockImplementation(async url => Response.json(url.includes('/lookup?') ? { results: [app] } : feed(entry)))
    f.playReviews.mockResolvedValue({ data: [playRow(' ')] })
    const { sources } = await f.read()
    expect(sources[0].reviews).toMatchObject([{ id: 'one', rating: 5, text: '' }])
    expect(sources[1].status).toBe('error')
    expect(() => parseAppleReview({ ...entry, 'im:rating': { label: 5 } })).toThrow()
  })
  it('다른 앱의 self 링크를 거절하고 Play의 숫자와 문자열 별점은 읽는다', async () => {
    const f = fixture()
    const other = feed()
    other.feed.link[0].attributes.href = '/id=123/'
    f.fetchMock.mockImplementation(async url => Response.json(url.includes('/lookup?') ? { results: [app] } : other))
    f.playReviews.mockResolvedValue({ data: [{ id: 'a', score: 5 }, { id: 'b', score: ' 5 ' }] })
    const { sources } = await f.read()
    expect(sources[0].status).toBe('error')
    expect(sources[1].reviews.map(row => row.rating)).toEqual([5, 5])
  })
  it('별점 평가 2개와 본문 리뷰 0개를 혼동하지 않는다', async () => {
    const f = fixture(); const result = await f.read()
    expect(result.sources[0]).toMatchObject({ status: 'ok', reviews: [], ratingSummary: { average: 5, ratingCount: 2, reviewCount: null } })
    expect(result.sources[1]).toMatchObject({ status: 'ok', ratingSummary: { average: null, ratingCount: null, reviewCount: null } })
    expect(result.sources[1].reviews).toHaveLength(1)
  })
  it('본문을 HTML로 변환하지 않고 그대로 보존한다', () => {
    expect(parseAppleReview(appleRow())).toMatchObject({ text: '<script>alert(1)</script> 원문', rating: 5, version: '0.1.2', reply: null, createdAt: '2026-10-03T03:00:00.000Z' })
  })
  it('개발자 답변과 앱 버전을 보존하고 링크는 고정된 스토어 주소로 만든다', () => {
    expect(parsePlayReview(playRow('a&b'))).toMatchObject({ reply: { text: '개발자 답변', updatedAt: '2026-09-18T06:57:59.000Z' }, url: 'https://play.google.com/store/apps/details?id=com.acttub.app&reviewId=a%26b' })
  })
  it('날짜·버전·닉네임이 없으면 추정하지 않는다', () => {
    expect(parsePlayReview({ id: 'id', score: 1, date: 'not a date' })).toMatchObject({ createdAt: null, version: null, author: null, reply: null, text: '' })
  })
  it.each([0, 6, true, null, '', 'oops', 2.5])('유효하지 않은 별점 %s는 0개로 숨기지 않는다', value => {
    expect(() => parsePlayReview({ id: 'x', score: value })).toThrow()
  })
  it('한 스토어 실패가 다른 스토어 리뷰를 가리지 않는다', async () => {
    const f = fixture(); f.fetchMock.mockRejectedValue(new Error('private diagnostic'))
    const result = await f.read()
    expect(result.sources[0]).toMatchObject({ status: 'error', ratingSummary: null, reviews: [] })
    expect(result.sources[0].error).not.toContain('private diagnostic')
    expect(result.sources[1].status).toBe('ok')
  })
  it('응답 구조 변경을 빈 리뷰로 처리하지 않는다', async () => {
    const f = fixture(); f.playReviews.mockResolvedValue({ unexpected: [] })
    expect((await f.read()).sources[1].status).toBe('error')
  })
  it('Apple 피드 구조 변경을 빈 리뷰로 처리하지 않는다', async () => {
    const f = fixture(); f.fetchMock.mockImplementation(async url => new Response(JSON.stringify(url.includes('/lookup?') ? { results: [app] } : { feed: {} })))
    expect((await f.read()).sources[0].status).toBe('error')
  })
  it('앱 식별자를 확인해 잘못된 앱의 빈 피드를 성공으로 보지 않는다', async () => {
    const f = fixture(); f.fetchMock.mockResolvedValue(new Response(JSON.stringify({ results: [] })))
    expect((await f.read()).sources[0].status).toBe('error')
  })
  it('Apple의 오래된 앱 메타데이터 행은 리뷰에 포함하지 않는다', async () => {
    const f = fixture(); f.fetchMock.mockImplementation(async url => new Response(JSON.stringify(url.includes('/lookup?') ? { results: [app] } : feed([{ 'im:name': { label: 'Acttub' } }, appleRow(), appleRow()]))))
    const result = await f.read()
    expect(result.sources[0].reviews).toHaveLength(1)
  })
  it('성공 응답은 10분 캐시하고 동시에 오는 요청도 합친다', async () => {
    const f = fixture(); await Promise.all([f.read(), f.read(), f.read()])
    expect(f.playReviews).toHaveBeenCalledTimes(1)
    expect(f.fetchMock).toHaveBeenCalledTimes(2)
    await f.read(); expect(f.playReviews).toHaveBeenCalledTimes(1)
    f.advance(600_001); await f.read(); expect(f.playReviews).toHaveBeenCalledTimes(2)
  })
  it('실패는 1분 후 재시도하고 정상인 다른 스토어 캐시는 유지한다', async () => {
    const f = fixture(); f.playReviews.mockRejectedValueOnce(new Error('timeout'))
    expect((await f.read()).sources[1].status).toBe('error')
    await f.read(); expect(f.playReviews).toHaveBeenCalledTimes(1)
    f.advance(60_001)
    expect((await f.read()).sources[1].status).toBe('ok')
    expect(f.playReviews).toHaveBeenCalledTimes(2); expect(f.fetchMock).toHaveBeenCalledTimes(2)
  })
  it('Play의 다음 페이지를 읽되 최대 2페이지·200개만 반환하고 제한을 알린다', async () => {
    const f = fixture()
    f.playReviews.mockResolvedValueOnce({ data: Array.from({ length: 150 }, (_, i) => playRow('a' + i)), nextPaginationToken: 'next' })
      .mockResolvedValueOnce({ data: Array.from({ length: 150 }, (_, i) => playRow('b' + i)), nextPaginationToken: 'more' })
    const result = await f.read()
    expect(result.sources[1].reviews).toHaveLength(200); expect(result.sources[1].hasMore).toBe(true)
    expect(f.playReviews).toHaveBeenCalledTimes(2)
    expect(f.playReviews.mock.calls[1][0]).toMatchObject({ nextPaginationToken: 'next', paginate: true, country: 'kr', lang: 'ko' })
  })
  it('중복·빈 페이지에서 반복 토큰을 따라 무한 요청하지 않는다', async () => {
    const f = fixture(); f.playReviews.mockResolvedValue({ data: [playRow()], nextPaginationToken: 'same' })
    expect((await f.read()).sources[1].status).toBe('error'); expect(f.playReviews).toHaveBeenCalledTimes(2)
  })
  it('외부 피드의 다음 URL을 직접 따라가지 않고 Apple의 고정 경로만 조회한다', async () => {
    const f = fixture()
    f.fetchMock.mockImplementation(async url => new Response(JSON.stringify(url.includes('/lookup?') ? { results: [app] } : feed([appleRow(url)], 'https://attacker.invalid/secret'))))
    const result = await f.read()
    expect(f.fetchMock).toHaveBeenCalledTimes(5)
    expect(f.fetchMock.mock.calls.every(([url]) => url.startsWith('https://itunes.apple.com/'))).toBe(true)
    expect(result.sources[0].hasMore).toBe(true)
  })
})

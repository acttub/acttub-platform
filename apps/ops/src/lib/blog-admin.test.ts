import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { AdminApiError } from './admin-api'
import { isSlug, readingMinutes } from './blog'
import { buildPostBody as build, readBlogPosts } from './blog-admin'
import { checked } from '../test/checked'

const buildPostBody = checked(build)

const read = (reply: unknown, options?: Parameters<typeof fakeApi>[1]) => {
  fakeApi(reply, options)
  return readBlogPosts()
}
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

const good = { title: '독백 연습 혼자 하는 법', slug: 'monologue-practice', summary: '요약', category: 'practice', app_cta: 'coaching', body_markdown: '## 소제목\n본문' }

describe('블로그 글 검사', () => {
  it('주소는 영문 소문자·숫자·하이픈만 받는다', () => {
    for (const ok of ['a', 'monologue-practice', 'a1-b2']) expect(isSlug(ok)).toBe(true)
    for (const bad of ['', 'Upper', 'a--b', '-a', 'a-', '한글', 'a b', 'a_b', 'a'.repeat(81)]) expect(isSlug(bad)).toBe(false)
  })
  it('읽는 시간은 빈칸을 빼고 500자에 1분, 적어도 1분이다', () => {
    expect([readingMinutes(''), readingMinutes('가 '.repeat(500)), readingMinutes('가'.repeat(501)), readingMinutes('😀'.repeat(500))]).toEqual([1, 1, 2, 1])
  })
  it('서버는 쓰는 중인 글도 네 칸을 모두 받아야 하므로 빈 칸을 먼저 알린다', () => {
    for (const [name, error] of [['title', '제목을 적어 주세요.'], ['body_markdown', '본문을 적어 주세요.'], ['summary', '검색에 보일 한 줄을 적어 주세요.'], ['slug', '주소를 적어 주세요.']]) expect(buildPostBody({ ...good, [name]: '  ' })).toEqual({ ok: false, error })
    expect(buildPostBody(good)).toEqual({ ok: true, body: { ...good, cover_image_url: null } })
  })
  it('길이를 넘거나 모르는 값이면 받지 않는다', () => {
    for (const bad of [{ title: 'a'.repeat(121) }, { slug: 'Bad Slug' }, { category: 'x' }, { app_cta: 'x' }, { summary: 'a'.repeat(161) }, { body_markdown: 'a'.repeat(100_001) }]) expect(buildPostBody({ ...good, ...bad }).ok, JSON.stringify(bad).slice(0, 40)).toBe(false)
    expect(buildPostBody({ ...good, summary: 'a'.repeat(160) }).ok).toBe(true)
    expect(buildPostBody(null).ok).toBe(false)
  })
  it('대표 그림은 올린 그림의 경로와 https 주소만 받는다', () => {
    for (const ok of ['/v2/blog/images/a.png', 'https://acttub.com/a.png']) expect(buildPostBody({ ...good, cover_image_url: ok })).toMatchObject({ ok: true, body: { cover_image_url: ok } })
    for (const bad of ['javascript:alert(1)', '//evil.example/a.png', 'http://a.example/a.png', '/a b.png']) expect(buildPostBody({ ...good, cover_image_url: bad }).ok, bad).toBe(false)
  })
  it('글 끝의 버튼을 비우면 없음으로 본다', () => {
    expect(buildPostBody({ ...good, app_cta: undefined })).toMatchObject({ ok: true, body: { app_cta: 'none' } })
  })
})

describe('운영 API 응답 읽기', () => {
  const row = { id: '7', slug: 'a', title: 'T', status: 'published', category: 'news', app_cta: 'reading', summary: 's', body_markdown: 'b', cover_image_url: null, published_at: '2026-10-27T00:00:00Z', created_at: '2026-10-26T00:00:00Z', updated_at: '2026-10-28T00:00:00Z' }
  it('글을 읽고 모르는 모양은 버린다', async () => {
    const [post, ...rest] = await read({ items: [row, { ...row, status: 'x' }, null] })
    expect(post).toMatchObject({ id: '7', status: 'published', category: 'news', app_cta: 'reading' })
    expect(rest).toEqual([])
    await expect(read({})).rejects.toThrow('서버가 준 값의 모양이 달라져 읽지 못했어요.')
  })
  it('빈 칸과 모르는 분류·앱 버튼은 기본값으로 읽는다', async () => {
    expect(await read({ items: [{ id: '7', slug: 'a', status: 'draft', category: 'x', app_cta: 'x' }] })).toEqual([{
      id: '7', slug: 'a', status: 'draft', title: '', summary: '', body_markdown: '', category: 'practice', app_cta: 'none',
      cover_image_url: null, published_at: null, created_at: null, updated_at: null,
    }])
  })
  it('목록은 최근 수정 순', async () => {
    const list = await read({ items: [row, { ...row, id: '8', updated_at: '2026-10-30T00:00:00Z' }] })
    expect(list.map((post) => post.id)).toEqual(['8', '7'])
  })
})

describe('운영 API 호출', () => {
  it('토큰을 서버에서 붙이고 404는 따로 알린다', async () => {
    const { call } = fakeApi({ detail: 'Not Found' }, { status: 404, token: 'secret' })
    const error = await readBlogPosts().catch((e: unknown) => e) as AdminApiError
    expect(error).toBeInstanceOf(AdminApiError)
    expect(error.message).toBe('운영 서버에 블로그가 아직 없어요.')
    expect(error.status).toBe(404)
    expect(String(call().url)).toBe('https://acttub.com/v2/admin/blog/posts')
    expect(call().headers.get('Authorization')).toBe('Bearer secret')
  })
  it('주소가 겹치면 바꾸라고 알린다', async () => {
    await expect(read({ detail: 'slug_taken' }, { status: 409 })).rejects.toThrow('다른 글이 쓰고 있는 주소예요.')
  })
  it('토큰이 없으면 부르지 않는다', async () => {
    const { api } = fakeApi({}, { token: '' })
    await expect(readBlogPosts()).rejects.toThrow('서버 열쇠')
    expect(api).not.toHaveBeenCalled()
  })
})

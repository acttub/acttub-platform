// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { AdminApiError } from './admin-api'
import { isSlug, renderMarkdown } from './blog'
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

  it('임시저장은 제목·주소·분류만 있으면 된다', () => {
    const result = buildPostBody({ ...good, summary: '', body_markdown: '' }, 'draft')
    expect(result.ok).toBe(true)
    if (result.ok) expect(result.body).toMatchObject({ slug: 'monologue-practice', status: 'draft', cover_image_url: null, app_cta: 'coaching' })
  })

  it('게시는 검색 요약과 본문이 있어야 한다', () => {
    expect(buildPostBody({ ...good, summary: '' }, 'published')).toEqual({ ok: false, error: '게시하려면 검색 요약을 적어 주세요.' })
    expect(buildPostBody({ ...good, body_markdown: '  ' }, 'published')).toEqual({ ok: false, error: '게시하려면 본문을 적어 주세요.' })
    expect(buildPostBody(good, 'published').ok).toBe(true)
  })

  it('제목·주소·분류·요약 길이를 거절한다', () => {
    expect(buildPostBody({ ...good, title: ' ' }, 'draft').ok).toBe(false)
    expect(buildPostBody({ ...good, title: 'a'.repeat(121) }, 'draft').ok).toBe(false)
    expect(buildPostBody({ ...good, slug: 'Bad Slug' }, 'draft').ok).toBe(false)
    expect(buildPostBody({ ...good, category: 'x' }, 'draft').ok).toBe(false)
    expect(buildPostBody({ ...good, app_cta: 'x' }, 'draft').ok).toBe(false)
    expect(buildPostBody({ ...good, summary: 'a'.repeat(161) }, 'draft').ok).toBe(false)
    expect(buildPostBody({ ...good, summary: 'a'.repeat(160) }, 'draft').ok).toBe(true)
    expect(buildPostBody({ ...good, cover_image_url: 'javascript:alert(1)' }, 'draft').ok).toBe(false)
    expect(buildPostBody(null, 'draft').ok).toBe(false)
  })

  it('앱 버튼을 비우면 없음으로 본다', () => {
    const result = buildPostBody({ ...good, app_cta: undefined }, 'draft')
    expect(result.ok && result.body.app_cta).toBe('none')
  })
})

describe('운영 API 응답 읽기', () => {
  const row = { id: '7', slug: 'a', title: 'T', status: 'published', category: 'news', app_cta: 'reading', summary: 's', body_markdown: 'b', cover_image_url: null, published_at: '2026-10-27T00:00:00Z', created_at: '2026-10-26T00:00:00Z', updated_at: '2026-10-28T00:00:00Z' }
  it('글을 읽고 모르는 모양은 버린다', async () => {
    const [post, ...rest] = await read({ items: [row, { ...row, status: 'x' }, null] })
    expect(post).toMatchObject({ id: '7', status: 'published', category: 'news', app_cta: 'reading' })
    expect(rest).toEqual([])
    await expect(read({})).rejects.toThrow('운영 API 응답 형식이 달라졌습니다.')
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
  it('토큰을 서버에서 붙이고 404는 서버 배포 전 안내로 바꾼다', async () => {
    const { call } = fakeApi({ detail: 'Not Found' }, { status: 404, token: 'secret' })
    const error = await readBlogPosts().catch((e: unknown) => e) as AdminApiError
    expect(error).toBeInstanceOf(AdminApiError)
    expect(error.message).toBe('운영 API에 블로그 경로가 아직 없습니다(서버 배포 전)')
    expect(error.status).toBe(404)
    expect(String(call().url)).toBe('https://acttub.com/v2/admin/blog/posts')
    expect(call().headers.get('Authorization')).toBe('Bearer secret')
  })
  it('주소가 겹치면 바꾸라고 알린다', async () => {
    await expect(read({ detail: 'slug_taken' }, { status: 409 })).rejects.toThrow('이미 쓰고 있는 주소')
  })
  it('토큰이 없으면 부르지 않는다', async () => {
    const { api } = fakeApi({}, { token: '' })
    await expect(readBlogPosts()).rejects.toThrow('서버 인증 설정')
    expect(api).not.toHaveBeenCalled()
  })
})

describe('미리보기 markdown', () => {
  it('HTML 은 글자 그대로 보이고 위험한 주소는 막는다', () => {
    const html = renderMarkdown('<script>alert(1)</script>\n[x](javascript:alert(1)) ![](javascript:x) **굵게**')
    expect(html).not.toContain('<script')
    expect(html).not.toContain('href="javascript')
    expect(html).not.toContain('src="javascript')
    expect(html).toContain('&lt;script&gt;')
    expect(html).toContain('<strong>굵게</strong>')
  })
  it('소제목·목록·이미지를 만든다', () => {
    const html = renderMarkdown('## 제목\n- a\n- b\n\n![](https://acttub.com/x.png)')
    expect(html).toContain('<h3>제목</h3>')
    expect(html).toContain('<ul><li>a</li><li>b</li></ul>')
    expect(html).toContain('<img src="https://acttub.com/x.png" alt="">')
  })
  it('태그에는 우리가 만든 속성만 있다', () => {
    const nested = ['![가 [나](https://a.example/)](https://b.example/x=1/)', '[![가](https://a.example/x.png)](https://b.example/x=1/)', '[가 ![나](https://a.example/)](https://b.example/x=1/)']
    for (const markdown of nested) {
      const box = document.createElement('div')
      box.innerHTML = renderMarkdown(markdown)
      const names = [...box.querySelectorAll('*')].flatMap((element) => element.getAttributeNames())
      expect(names.filter((name) => !['src', 'alt', 'href', 'target', 'rel'].includes(name)), markdown).toEqual([])
      expect(box.querySelectorAll('img, a'), markdown).toHaveLength(1)
    }
  })
  it('주소에 든 별표는 그대로 두고, 굵은 글씨는 링크 안팎에서 된다', () => {
    expect(renderMarkdown('[가](https://a.example/*b*)')).toContain('href="https://a.example/*b*"')
    expect(renderMarkdown('**[가](https://a.example/)** [**나**](https://a.example/)')).toBe(
      '<p><strong><a href="https://a.example/" target="_blank" rel="noopener noreferrer">가</a></strong> <a href="https://a.example/" target="_blank" rel="noopener noreferrer"><strong>나</strong></a></p>',
    )
  })
})

import { describe, expect, it, vi } from 'vitest'
import { createBlogHandler, createBlogImageHandler } from './blog-route'

const row = { id: '9', slug: 'monologue-practice', title: 'T', status: 'draft', category: 'practice', app_cta: 'none' }
const good = { title: 'T', slug: 'monologue-practice', summary: 's', category: 'practice', app_cta: 'none', body_markdown: 'b' }
const post = (body: unknown, origin = 'https://ops.acttub.com') =>
  new Request('https://ops.acttub.com/ops/blog.json', { method: 'POST', headers: { 'Content-Type': 'application/json', origin }, body: JSON.stringify(body) })
const png = (size = 10, origin = 'https://ops.acttub.com', type = 'image/png') =>
  new Request('https://ops.acttub.com/ops/blog-image.json', { method: 'POST', headers: { 'Content-Type': type, origin }, body: new Uint8Array(size).fill(1) })

describe('블로그 라우트', () => {
  it('로그인하지 않으면 운영 API를 부르지 않는다', async () => {
    const call = vi.fn()
    const handler = createBlogHandler({ authenticate: async () => false, call, list: call })
    for (const request of [new Request('https://ops.acttub.com/ops/blog.json'), post({ action: 'save', status: 'draft', post: good })]) expect((await handler(request)).status).toBe(401)
    expect((await createBlogImageHandler({ authenticate: async () => false, call })(png())).status).toBe(401)
    expect(call).not.toHaveBeenCalled()
  })

  it('새 글은 POST, 기존 글은 PATCH 로 보낸다', async () => {
    const call = vi.fn(async () => row)
    const handler = createBlogHandler({ authenticate: async () => true, call: call as never })
    expect((await handler(post({ action: 'save', status: 'draft', post: good }))).status).toBe(200)
    expect(call).toHaveBeenLastCalledWith('/blog/posts', { method: 'POST', body: expect.objectContaining({ status: 'draft', slug: 'monologue-practice' }) })
    await handler(post({ action: 'save', id: '9', status: 'published', post: good }))
    expect(call).toHaveBeenLastCalledWith('/blog/posts/9', { method: 'PATCH', body: expect.objectContaining({ status: 'published' }) })
  })

  it('검사에 실패하거나 다른 사이트에서 오면 보내지 않는다', async () => {
    const call = vi.fn()
    const handler = createBlogHandler({ authenticate: async () => true, call })
    expect((await handler(post({ action: 'save', status: 'draft', post: { ...good, slug: 'Bad' } }))).status).toBe(422)
    expect((await handler(post({ action: 'save', status: 'live', post: good }))).status).toBe(400)
    expect((await handler(post({ action: 'save', id: '../x', status: 'draft', post: good }))).status).toBe(400)
    expect((await handler(post({ action: 'save', status: 'draft', post: good }, 'https://evil.example'))).status).toBe(403)
    expect(call).not.toHaveBeenCalled()
  })

  it('이미지는 형식·용량을 확인한 뒤 올린다', async () => {
    const call = vi.fn(async () => ({ url: 'https://acttub.com/img/a.png' }))
    const handler = createBlogImageHandler({ authenticate: async () => true, call: call as never })
    expect((await handler(png(10, 'https://ops.acttub.com', 'image/gif'))).status).toBe(415)
    expect((await handler(png(2 * 1024 * 1024 + 1))).status).toBe(413)
    expect((await handler(png(10, 'https://evil.example'))).status).toBe(403)
    expect(call).not.toHaveBeenCalled()
    const ok = await handler(png())
    expect(await ok.json()).toEqual({ url: 'https://acttub.com/img/a.png' })
    expect(call).toHaveBeenCalledWith('/blog-images', { method: 'POST', form: expect.any(FormData) })
  })
})

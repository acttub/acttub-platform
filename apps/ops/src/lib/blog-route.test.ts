import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { GET, POST, postImage } from './blog-route'

const row = { id: '9', slug: 'monologue-practice', title: 'T', status: 'draft', category: 'practice', app_cta: 'none' }
const good = { title: 'T', slug: 'monologue-practice', summary: 's', category: 'practice', app_cta: 'none', body_markdown: 'b' }
const at = (request: Request) => ({ request, url: new URL(request.url) }) as never
const save = async (body: unknown, origin = 'https://ops.acttub.com') =>
  POST(at(new Request('https://ops.acttub.com/ops/blog.json', { method: 'POST', headers: { 'Content-Type': 'application/json', origin }, body: JSON.stringify(body) })))
const send = async (size = 10, origin = 'https://ops.acttub.com', type = 'image/png') =>
  postImage(at(new Request('https://ops.acttub.com/ops/blog-image.json', { method: 'POST', headers: { 'Content-Type': type, origin }, body: new Uint8Array(size).fill(1) })))
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

describe('블로그 라우트', () => {
  it('목록을 돌려준다', async () => {
    fakeApi({ items: [row] })
    expect(await (await GET(at(new Request('https://ops.acttub.com/ops/blog.json')))).json()).toMatchObject({ posts: [row] })
  })

  it('새 글은 POST, 기존 글은 PATCH 로 보낸다', async () => {
    const sent = ({ url, init }: ReturnType<ReturnType<typeof fakeApi>['call']>) => [url.pathname, init.method, JSON.parse(String(init.body))]
    const fresh = fakeApi(row)
    const response = await save({ action: 'save', id: '', status: 'draft', post: good })
    expect([response.status, (await response.json()).post.id]).toEqual([200, '9'])
    expect(sent(fresh.call())).toEqual(['/v2/admin/blog/posts', 'POST', expect.objectContaining({ status: 'draft', slug: 'monologue-practice' })])
    const old = fakeApi(row)
    await save({ action: 'save', id: '9', status: 'published', post: good })
    expect(sent(old.call())).toEqual(['/v2/admin/blog/posts/9', 'PATCH', expect.objectContaining({ status: 'published' })])
  })

  it('검사에 실패하거나 다른 사이트에서 오면 보내지 않는다', async () => {
    const { api } = fakeApi(row)
    expect((await save({ action: 'save', status: 'draft', post: { ...good, slug: 'Bad' } })).status).toBe(422)
    expect((await save({ action: 'save', status: 'live', post: good })).status).toBe(400)
    expect((await save({ action: 'drop', status: 'draft', post: good })).status).toBe(400)
    for (const id of ['../x', 0, false]) expect((await save({ action: 'save', id, status: 'draft', post: good })).status).toBe(400)
    expect((await save({ action: 'save', status: 'draft', post: good }, 'https://evil.example')).status).toBe(403)
    expect(api).not.toHaveBeenCalled()
  })

  it('이미지는 형식·용량을 확인한 뒤 올린다', async () => {
    const { api, call } = fakeApi({ url: 'https://acttub.com/img/a.png' })
    expect((await send(10, 'https://ops.acttub.com', 'image/gif')).status).toBe(415)
    expect((await send(2 * 1024 * 1024 + 1)).status).toBe(413)
    expect((await send(10, 'https://evil.example')).status).toBe(403)
    expect(api).not.toHaveBeenCalled()
    expect(await (await send()).json()).toEqual({ url: 'https://acttub.com/img/a.png' })
    expect([call().url.pathname, call().init.method]).toEqual(['/v2/admin/blog-images', 'POST'])
    expect(((call().init.body as FormData).get('image') as File).name).toBe('blog.png')
  })
})

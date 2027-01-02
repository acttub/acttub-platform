import { afterEach, describe, expect, it, vi } from 'vitest'
import { POST } from '../pages/ops/blog.json'
import { fakeApi } from '../test/fake-api'
import { press } from '../test/press'
import { postImage } from './blog-route'

const row = { id: '9', slug: 'monologue-practice', title: 'T', status: 'draft', category: 'practice', app_cta: 'none' }
const good = { title: 'T', slug: 'monologue-practice', summary: 's', category: 'practice', app_cta: 'none', body_markdown: 'b' }
const at = (request: Request) => ({ request, url: new URL(request.url) }) as never
const send = async (size = 10, origin = 'https://ops.example.com', type = 'image/png') =>
  postImage(at(new Request('https://ops.example.com/ops/blog-image.json', { method: 'POST', headers: { 'Content-Type': type, origin }, body: new Uint8Array(size).fill(1) }))) as Promise<Response>
const sent = ({ url, init }: ReturnType<ReturnType<typeof fakeApi>['call']>) => [url.pathname, init.method, JSON.parse(String(init.body))]
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

describe('글 저장', () => {
  it('제목과 주소만 다듬고 본문의 빈칸은 그대로 보낸다. 모르는 칸은 보내지 않는다', async () => {
    const { call } = fakeApi(row)
    expect((await press(POST, { ...good, title: ' a ', slug: ' a ', app_cta: null, body_markdown: '  abc  ', extra: 1, status: 'draft' }))[0]).toBe(200)
    expect(sent(call())[2]).toEqual({ slug: 'a', title: 'a', summary: 's', category: 'practice', cover_image_url: null, body_markdown: '  abc  ', app_cta: 'none', status: 'draft' })
  })
  it('새 글은 만들고, 있던 글은 그 글만 고친다', async () => {
    const fresh = fakeApi(row)
    const [status, answer] = await press(POST, { ...good, id: '', status: 'draft' })
    expect([status, answer.post.id]).toEqual([200, '9'])
    expect(sent(fresh.call())).toEqual(['/v2/admin/blog/posts', 'POST', expect.objectContaining({ status: 'draft', slug: 'monologue-practice' })])
    const old = fakeApi(row)
    await press(POST, { ...good, id: '9', status: 'published' })
    expect(sent(old.call())).toEqual(['/v2/admin/blog/posts/9', 'PATCH', expect.objectContaining({ status: 'published' })])
  })
  it('고쳐야 할 것이 있거나 다른 사이트에서 오면 보내지 않는다', async () => {
    const { api } = fakeApi(row)
    expect(await press(POST, { ...good, slug: 'Bad', status: 'draft' })).toEqual([422, { error: '주소는 영어 소문자와 숫자, 하이픈(-)으로 적어 주세요. 예: practice-alone' }])
    expect((await press(POST, { ...good, status: 'live' }))[0]).toBe(400)
    for (const id of ['../x', 0, false]) expect((await press(POST, { ...good, id, status: 'draft' }))[0]).toBe(400)
    expect((await press(POST, { ...good, status: 'draft' }, 'https://evil.example'))[0]).toBe(403)
    expect(api).not.toHaveBeenCalled()
  })
  it('다른 글이 쓰는 주소면 바꾸라고 알린다', async () => {
    fakeApi({ detail: 'slug_taken' }, { status: 409 })
    expect(await press(POST, { ...good, status: 'draft' })).toEqual([422, { error: '다른 글이 쓰고 있는 주소예요. 다른 주소로 바꿔 주세요.' }])
  })
})

describe('그림 올리기', () => {
  it('형식과 크기를 확인한 뒤 올리고, 서버가 준 경로를 그대로 돌려준다', async () => {
    const url = '/v2/blog/images/00112233-4455-6677-8899-aabbccddeeff.png'
    const { api, call } = fakeApi({ url })
    expect((await send(10, undefined, 'image/gif')).status).toBe(415)
    expect((await send(2 * 1024 * 1024 + 1)).status).toBe(413)
    expect((await send(10, 'https://evil.example')).status).toBe(403)
    expect(api).not.toHaveBeenCalled()
    expect(await (await send()).json()).toEqual({ url })
    expect([call().url.pathname, call().init.method]).toEqual(['/v2/admin/blog-images', 'POST'])
    expect(((call().init.body as FormData).get('image') as File).name).toBe('blog.png')
  })
})

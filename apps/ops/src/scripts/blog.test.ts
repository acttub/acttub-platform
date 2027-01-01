import { experimental_AstroContainer as AstroContainer } from 'astro/container'
// @ts-expect-error 타입 묶음이 없다. 시험에서만 쓴다.
import { JSDOM } from 'jsdom'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import PostForm from '../components/ui/PostForm.astro'
import type { BlogPost } from '../lib/blog-admin'

const ID = '00112233-4455-6677-8899-aabbccddeeff'
const row: BlogPost = { id: ID, slug: 'practice-alone', status: 'draft', title: '혼자 맞추는 법', summary: '세 가지', body_markdown: '본문', category: 'practice', app_cta: 'none', cover_image_url: null, published_at: null, created_at: '2026-12-25T05:00:00Z', updated_at: '2026-12-25T05:20:00Z' }
// Astro 화면은 노드에서만 그려진다. 그린 글자를 시험마다 새로 만든 창에 넣는다.
const container = await AstroContainer.create()
const GLOBALS = ['document', 'history', 'location', 'localStorage', 'sessionStorage', 'FormData', 'Event', 'HTMLElement', 'HTMLAnchorElement', 'HTMLImageElement']
/** 서버에 보낸 것과, 서버가 줄 답. */
let sent: Record<string, string>[] = [], reply: (body: Record<string, string>) => Response | Promise<Response>

beforeEach(() => {
  sent = []
  reply = (body) => Response.json({ post: { ...row, ...body, id: ID, published_at: body.status === 'published' ? '2026-12-25T05:32:00Z' : null } })
  vi.useFakeTimers({ now: Date.parse('2026-12-25T05:20:00Z') })
  vi.stubGlobal('fetch', async (_: string, init: RequestInit) => { const body = JSON.parse(String(init.body)); sent.push(body); return reply(body) })
  const { window } = new JSDOM('', { url: 'https://ops.example.com/ops/blog/new' })
  for (const name of GLOBALS) vi.stubGlobal(name, window[name])
  vi.stubGlobal('addEventListener', window.addEventListener.bind(window))
})
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.resetModules()
})
async function open(post?: BlogPost) {
  document.body.innerHTML = (await container.renderToString(PostForm, { props: { post } })).replace(/^[\s\S]*<main/, '<main').replace(/<\/main>[\s\S]*$/, '</main>')
  await import('./blog')
}
const at = <E extends HTMLElement>(selector: string) => document.querySelector<E>(selector)!
const state = () => at('[data-state]').textContent
function write(values: Record<string, string>) {
  for (const [name, value] of Object.entries(values)) {
    const field = at<HTMLInputElement>(`[name=${name}]`)
    field.value = value
    field.dispatchEvent(new Event('input', { bubbles: true }))
  }
}
const rest = (ms = 2_000) => vi.advanceTimersByTimeAsync(ms)
const press = async (selector: string) => { at(selector).click(); await rest(0) }

it('새 글은 네 칸이 다 차면 한 번 만들고, 그 뒤로는 그 글을 고친다', async () => {
  await open()
  write({ title: '혼자 맞추는 법', body_markdown: '본문' })
  expect(state()).toBe('검색에 보일 한 줄, 주소를 적으면 저장돼요')
  await rest()
  expect(sent).toEqual([])
  write({ summary: '세 가지', slug: 'Practice Alone' })
  await rest()
  expect(sent).toMatchObject([{ id: '', status: 'draft', slug: 'practice-alone', title: '혼자 맞추는 법' }])
  expect([state(), location.pathname, localStorage.getItem('ops-blog-new')]).toEqual(['14:20에 저장됨', `/ops/blog/${ID}`, null])
  write({ body_markdown: '본문 둘' })
  await rest()
  expect(sent[1]).toMatchObject({ id: ID, status: 'draft', body_markdown: '본문 둘' })
})

it('저장하는 동안 더 쓴 글은 앞의 저장이 끝난 뒤에 보낸다', async () => {
  let finish = () => {}
  const normal = reply
  reply = (body) => new Promise((done) => { finish = () => done(normal(body) as Response) })
  await open()
  write({ title: '가', body_markdown: '나', summary: '다', slug: 'a' })
  await rest()
  write({ body_markdown: '나중' })
  await rest()
  expect(sent).toHaveLength(1)
  reply = normal
  finish()
  await rest()
  expect(sent.map(({ id, body_markdown }) => [id, body_markdown])).toEqual([['', '나'], [ID, '나중']])
})

it('다 차지 않은 새 글은 이 브라우저에 두었다가 다시 열 때 이어 준다', async () => {
  await open()
  write({ title: '쓰다 만 글' })
  vi.resetModules()
  await open()
  expect([at<HTMLInputElement>('[name=title]').value, at('[data-toast] .words').textContent]).toEqual(['쓰다 만 글', '쓰다 만 글을 이어서 열었어요'])
})

it('게시한 글은 저절로 바꾸지 않는다. 올리기를 눌러야 바뀌고, 내린 글은 되돌릴 수 있다', async () => {
  await open({ ...row, status: 'published', published_at: '2026-12-18T05:00:00Z' })
  expect(state()).toBe('게시됨 · 12월 18일')
  write({ body_markdown: '고친 본문' })
  await rest(60_000)
  expect([sent, state()]).toEqual([[], '고친 내용을 아직 올리지 않았어요'])
  await press('[data-save=published]')
  expect(sent).toMatchObject([{ id: ID, status: 'published', body_markdown: '고친 본문' }])
  await press('[data-save=draft]')
  expect([sent[1].status, at('[data-toast] .words').textContent, at('[data-save=draft]').hidden]).toEqual(['draft', '글을 내렸어요', true])
  await press('[data-toast] button')
  expect(sent[2].status).toBe('published')
})

it('저장하지 못하면 글을 남긴 채 알리고, 다시 저장하면 사라진다', async () => {
  await open(row)
  const normal = reply
  reply = () => { throw new TypeError('Failed to fetch') }
  write({ body_markdown: '고친 본문' })
  await rest()
  expect([state(), at('[data-failed]').hidden, at('[data-failed] span').textContent]).toEqual(['저장하지 못함', false, '저장하지 못했어요. 쓴 글은 이 화면에 남아 있어요.'])
  reply = normal
  await press('[data-failed] button')
  expect([sent[1].body_markdown, at('[data-failed]').hidden, at<HTMLInputElement>('[name=body_markdown]').value]).toEqual(['고친 본문', true, '고친 본문'])
})

it('다른 글이 쓰는 주소면 그 칸에서 알리고, 바꾸면 다시 저장한다', async () => {
  await open(row)
  const normal = reply
  reply = () => Response.json({ error: '다른 글이 쓰고 있는 주소예요. 다른 주소로 바꿔 주세요.' }, { status: 422 })
  write({ slug: 'taken' })
  await rest()
  expect([at('#slug-help').textContent, at('#slug').getAttribute('aria-invalid'), at('[data-failed]').hidden]).toEqual(['다른 글이 쓰고 있는 주소예요. 다른 주소로 바꿔 주세요.', 'true', true])
  reply = normal
  write({ slug: 'mine' })
  await rest()
  expect([sent[1].slug, at('#slug-help').textContent]).toEqual(['mine', 'acttub.com/blog/mine'])
})

it('소제목과 목록은 고른 줄에 붙이고, 다시 누르면 뗀다', async () => {
  await open({ ...row, body_markdown: '하나\n둘\n셋' })
  const body = at<HTMLTextAreaElement>('[name=body_markdown]')
  body.setSelectionRange(0, 4)
  await press('[data-tool=list]')
  expect(body.value).toBe('- 하나\n- 둘\n셋')
  body.setSelectionRange(0, 8)
  await press('[data-tool=list]')
  expect(body.value).toBe('하나\n둘\n셋')
  body.setSelectionRange(3, 4)
  await press('[data-tool=bold]')
  expect([body.value, body.value.slice(body.selectionStart, body.selectionEnd)]).toEqual(['하나\n**둘**\n셋', '둘'])
})

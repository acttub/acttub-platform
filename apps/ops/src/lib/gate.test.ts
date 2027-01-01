import { beforeEach, describe, expect, it, vi } from 'vitest'
import { onRequest } from '../middleware'
import { COOKIE_NAME, makeSessionValue } from './admin-auth'
import { gate } from './gate'
import { forgetPages } from './page-memory'

const page = vi.fn(async (_rewrite?: unknown) => new Response('화면'))
beforeEach(() => {
  forgetPages()
  page.mockReset().mockImplementation(async () => new Response('화면'))
  vi.stubEnv('ADMIN_PASSWORD', 'pw')
  vi.stubEnv('ADMIN_SECRET', 'secret')
})

type Visit = { form?: Record<string, string>; signedIn?: boolean; route?: string; door?: typeof gate | typeof onRequest }
async function visit(path: string, { form, signedIn = false, route = '', door = gate }: Visit = {}) {
  const url = new URL(path, 'https://ops.acttub.com')
  const headers = new Headers()
  if (signedIn) headers.set('cookie', `${COOKIE_NAME}=${encodeURIComponent(makeSessionValue(new Request(url)))}`)
  const request = new Request(url, form ? { method: 'POST', body: new URLSearchParams(form), headers } : { headers })
  const cookies = { set: vi.fn(), delete: vi.fn() }
  const locals: App.Locals = {}
  const redirect = (to: string) => new Response(null, { status: 302, headers: { Location: to } })
  const response = (await door({ url, request, cookies, locals, redirect, routePattern: route } as never, page as never)) as Response
  return { response, cookies, locals, to: response.headers.get('Location') }
}

describe('로그인하지 않은 요청', () => {
  it('어느 화면이든 그 자리에서 비밀번호를 묻는다. 주소가 달라 보여도 고른 화면이 /ops 아래면 묻는다', async () => {
    for (const [path, route] of [['/ops'], ['/ops/sessions?q=1'], ['/ops/actors/7c21a0e1'], ['/ops/reports/'], ['/%6fps/users', '/ops/users']]) {
      const { locals } = await visit(path, { route })
      expect(locals.login, path).toEqual({})
      expect(new URL((page.mock.lastCall![0] as Request).url).pathname).toBe('/ops/login')
    }
  })

  it('화면 안에 채울 것을 주는 주소는 401 로 답하고 화면 코드까지 가지 않는다', async () => {
    for (const [path, route] of [['/ops/reading-playback.json?id=x'], ['/ops/parts/todos'], ['/ops/parts/recent/'], ['/x', '/ops/latest.json']]) {
      const { response } = await visit(path, { route })
      expect([response.status, await response.json()], path).toEqual([401, { error: '로그인이 풀렸어요. 화면을 새로 열어 주세요.' }])
    }
    expect(page).not.toHaveBeenCalled()
  })

  it('비밀번호가 맞으면 쿠키를 심고 보려던 화면으로, 틀리면 까닭과 함께 다시 묻는다', async () => {
    const right = await visit('/ops/sessions?q=1', { form: { action: 'login', password: 'pw' } })
    expect([right.response.status, right.to]).toEqual([302, '/ops/sessions?q=1'])
    expect(right.cookies.set).toHaveBeenCalledWith(COOKIE_NAME, expect.any(String), expect.objectContaining({ httpOnly: true, secure: true }))
    const wrong = await visit('/ops', { form: { action: 'login', password: 'no' } })
    expect(wrong.locals.login).toEqual({ status: 200, message: '비밀번호가 맞지 않아요. 다시 넣어 주세요.' })
    expect(wrong.cookies.set).not.toHaveBeenCalled()
  })

  it('로그인이 풀린 뒤에 누른 단추는 화면 코드까지 가지 않고 로그인 화면으로 돌아간다', async () => {
    const { response, to } = await visit('/ops', { form: { action: 'refresh' } })
    expect([response.status, to]).toEqual([302, '/ops'])
    expect(page).not.toHaveBeenCalled()
  })
})

it('로그인했으면 화면으로 보내고, 화면은 받은 양식을 locals 에서 쓴다', async () => {
  const { response, locals } = await visit('/ops', { signedIn: true, form: { action: 'refresh', unit: 'week' } })
  expect(await response.text()).toBe('화면')
  expect(locals.form?.get('unit')).toBe('week')
})

describe('기억한 화면(page-memory.ts)', () => {
  const html = () => page.mockImplementation(async (rewrite) => new Response(rewrite ? '로그인 화면' : '<body>운영 숫자</body>', { headers: { 'Content-Type': 'text/html' } }))
  const text = async (...args: Parameters<typeof visit>) => (await visit(...args)).response.text()

  it('로그인한 사람만 받는다', async () => {
    html()
    for (const path of ['/ops', '/ops/users']) expect(await text(path, { signedIn: true })).toContain('운영 숫자')
    page.mockClear()
    expect(await text('/ops', { signedIn: true })).toContain('운영 숫자')
    expect(page).not.toHaveBeenCalled() // 기억한 것을 받았다
    expect(await text('/ops')).toBe('로그인 화면')
    expect(await text('/ops/users')).toBe('로그인 화면')
  })

  it('로그인한 사람이 무엇이든 보내면 모두 잊는다. 답을 못 했어도 잊는다', async () => {
    html()
    for (const [path, action] of [['/ops', 'refresh'], ['/ops/blog.json', 'save']]) {
      await visit('/ops/users', { signedIn: true })
      await visit(path, { form: { action }, signedIn: true })
      page.mockClear()
      await visit('/ops/users', { signedIn: true })
      expect(page, `${path} ${action}`).toHaveBeenCalledOnce()
    }
    page.mockRejectedValueOnce(new Error('고장'))
    await expect(visit('/ops/blog.json', { form: {}, signedIn: true })).rejects.toThrow('고장')
    page.mockClear()
    await visit('/ops/users', { signedIn: true })
    expect(page).toHaveBeenCalledOnce()
  })

  it('로그인하지 않은 사람이 보낸 것으로는 잊지 않는다', async () => {
    html()
    await visit('/ops/users', { signedIn: true })
    for (const [path, action] of [['/ops', 'refresh'], ['/ops', 'login'], ['/ops', 'logout'], ['/ops/users', 'x'], ['/ops/blog.json', 'save']]) {
      await visit(path, { form: { action, password: 'pw' } })
    }
    page.mockClear()
    await visit('/ops/users', { signedIn: true })
    expect(page).not.toHaveBeenCalled()
  })
})

it('로그아웃하면 쿠키를 지우고 /ops 로 간다', async () => {
  const { cookies, to } = await visit('/ops', { signedIn: true, form: { action: 'logout' } })
  expect([cookies.delete.mock.calls[0][0], to]).toEqual([COOKIE_NAME, '/ops'])
})

it('광고 관리 주소에서도 로그아웃된다. 로그인해도 다른 화면 코드까지는 가지 않는다', async () => {
  const ads = (path: string, form?: Visit['form']) => visit(`https://ad.acttub.com${path}`, { signedIn: true, form, door: onRequest })
  const { cookies, to } = await ads('/ops', { action: 'logout' })
  expect([cookies.delete.mock.calls[0]?.[0], to]).toEqual([COOKIE_NAME, '/ops'])
  for (const path of ['/ops', '/ops/users', '/ops/latest.json', '/ops/parts/todos', '/ops/counts.json', '/ops/blog', '/none']) {
    const { response, to } = await ads(path)
    expect([to, response.headers.get('Cache-Control')], path).toEqual(['/ops/app-ads', 'private, no-store'])
  }
  expect((await ads('/ops', { action: 'refresh' })).to).toBe('/ops/app-ads')
  expect(page).not.toHaveBeenCalled()
  expect(await (await ads('/ops/app-ads')).response.text()).toBe('화면')
})

it('/ops 아래는 어디에도 담아 두지 않게 하고, 이름이나 서명 주소가 있는 화면은 바깥에 주소를 알리지 않는다', async () => {
  const header = async (path: string, name: string) => (await visit(path, { signedIn: true })).response.headers.get(name)
  for (const path of ['/ops', '/ops/users', '/ops/subscribers', '/ops/upload-playback.json']) {
    expect(await header(path, 'Cache-Control')).toBe('private, no-store')
    expect(await header(path, 'X-Robots-Tag')).toBe('noindex, nofollow')
  }
  for (const path of ['/ops/sessions', '/ops/sessions/c1', '/ops/reading-sessions/r1', '/ops/challenge-videos/e1', '/ops/uploads', '/ops/uploads/u1', '/ops/upload-playback.json', '/ops/actors', '/ops/actors/7c21a0e1', '/ops/parts/todos', '/ops/reports', '/ops/inquiries', '/ops/feedback', '/ops/acquisition', '/ops/system', '/ops/challenges', '/ops/challenges/new', '/ops/posters', '/ops/posters/p1', '/ops/posters.json', '/ops/poster-image.json']) expect(await header(path, 'Referrer-Policy')).toBe('no-referrer')
  for (const path of ['/ops', '/ops/users']) expect(await header(path, 'Referrer-Policy')).toBeNull()
  expect(await header('/', 'Cache-Control')).toBeNull()
})

it('빌드한 서버만 첫 요청 때 저장본과 운영 숫자를 한 번 받아 둔다. 못 받아도 문은 그대로 연다', async () => {
  let asked = 0 // vi.fn 은 실패한 답을 대신 받아 주어, 아무도 안 받은 오류를 가린다
  vi.doMock('./ops-data', () => ({ readSnapshot: async () => { asked++; throw new Error('운영 API 가 아직 안 켜졌다') } }))
  for (const built of [false, true]) {
    vi.stubEnv('PROD', built)
    vi.resetModules()
    const { onRequest: door } = await import('../middleware')
    for (const path of ['/ops', '/ops/sessions']) expect((await visit(path, { door })).locals.login).toBeTruthy()
    expect(asked).toBe(built ? 1 : 0)
  }
})

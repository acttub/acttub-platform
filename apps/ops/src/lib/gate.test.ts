import { beforeEach, describe, expect, it, vi } from 'vitest'
import { COOKIE_NAME, makeSessionValue } from './admin-auth'
import { gate } from './gate'

const page = vi.fn(async (_rewrite?: unknown) => new Response('화면'))
beforeEach(() => {
  page.mockClear()
  vi.stubEnv('ADMIN_PASSWORD', 'pw')
  vi.stubEnv('ADMIN_SECRET', 'secret')
})

async function visit(path: string, { form, signedIn = false }: { form?: Record<string, string>; signedIn?: boolean } = {}) {
  const url = new URL(path, 'https://ops.acttub.com')
  const headers = new Headers()
  if (signedIn) headers.set('cookie', `${COOKIE_NAME}=${encodeURIComponent(await makeSessionValue(new Request(url)))}`)
  const request = new Request(url, form ? { method: 'POST', body: new URLSearchParams(form), headers } : { headers })
  const cookies = { set: vi.fn(), delete: vi.fn() }
  const locals: App.Locals = {}
  const redirect = (to: string) => new Response(null, { status: 302, headers: { Location: to } })
  const response = await gate({ url, request, cookies, locals, redirect } as never, page as never)
  return { response, cookies, locals, to: response.headers.get('Location') }
}

describe('로그인하지 않은 요청', () => {
  it('그 자리에서 비밀번호를 묻는 화면은 로그인 화면으로 바꿔 그린다', async () => {
    for (const [path, title] of [['/ops', '운영 모니터링'], ['/ops/sessions?q=1', '코칭 영상·대화'], ['/ops/subscribers/', '구독'], ['/ops/langfuse/abc', 'LLM 원문']]) {
      const { locals } = await visit(path)
      expect(locals.login).toEqual({ title })
      expect(new URL((page.mock.lastCall![0] as Request).url).pathname).toBe('/ops/login')
    }
  })

  it('다른 화면은 /ops 로 보내고, JSON 은 401 로 답한다. 어느 쪽도 화면 코드까지 가지 않는다', async () => {
    for (const path of ['/ops/challenge-videos', '/ops/reading-sessions', '/ops/uploads', '/ops/users']) expect((await visit(path)).to).toBe('/ops')
    const { response } = await visit('/ops/reading-playback.json?id=x')
    expect([response.status, await response.json()]).toEqual([401, { error: '로그인이 필요합니다.' }])
    expect(page).not.toHaveBeenCalled()
  })

  it('비밀번호가 맞으면 쿠키를 심고 그 화면으로, 틀리면 까닭과 함께 다시 묻는다', async () => {
    const right = await visit('/ops/sessions?q=1', { form: { action: 'login', password: 'pw' } })
    expect([right.response.status, right.to]).toEqual([302, '/ops/sessions'])
    expect(right.cookies.set).toHaveBeenCalledWith(COOKIE_NAME, expect.any(String), expect.objectContaining({ httpOnly: true, secure: true }))
    const wrong = await visit('/ops', { form: { action: 'login', password: 'no' } })
    expect(wrong.locals.login).toMatchObject({ title: '운영 모니터링', status: 200, message: expect.any(String) })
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

it('로그아웃하면 쿠키를 지우고 /ops 로 간다', async () => {
  const { cookies, to } = await visit('/ops', { signedIn: true, form: { action: 'logout' } })
  expect([cookies.delete.mock.calls[0][0], to]).toEqual([COOKIE_NAME, '/ops'])
})

it('/ops 아래는 어디에도 담아 두지 않게 하고, 이름이나 서명 주소가 있는 화면은 바깥에 주소를 알리지 않는다', async () => {
  const header = async (path: string, name: string) => (await visit(path, { signedIn: true })).response.headers.get(name)
  for (const path of ['/ops', '/ops/users', '/ops/subscribers', '/ops/upload-playback.json']) {
    expect(await header(path, 'Cache-Control')).toBe('private, no-store')
    expect(await header(path, 'X-Robots-Tag')).toBe('noindex, nofollow')
  }
  for (const path of ['/ops/sessions', '/ops/advisors', '/ops/uploads', '/ops/upload-playback.json']) expect(await header(path, 'Referrer-Policy')).toBe('no-referrer')
  for (const path of ['/ops', '/ops/users']) expect(await header(path, 'Referrer-Policy')).toBeNull()
  expect(await header('/', 'Cache-Control')).toBeNull()
})

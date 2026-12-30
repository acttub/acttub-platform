import { AdminApiError, adminErrorMessage } from './admin-api'
import { isLoggedIn } from './admin-auth'
import { IMAGE_TYPES, MAX_IMAGE_BYTES, blogCall, buildPostBody, isPostId, parsePost, readBlogPosts } from './blog-admin'

const headers = {
  'Cache-Control': 'private, no-store',
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'X-Robots-Tag': 'noindex, nofollow',
}
const json = (body: unknown, status = 200) => Response.json(body, { status, headers })

type Dependencies = {
  authenticate?: (request: Request) => Promise<boolean>
  call?: typeof blogCall
  list?: typeof readBlogPosts
}

/** 같은 사이트에서 온 요청인가(쿠키가 SameSite=Strict 라 한 번 더 확인하는 정도). */
function sameOrigin(request: Request, url: URL): boolean {
  const origin = request.headers.get('origin')
  return !origin || origin === url.origin
}

function fail(error: unknown): Response {
  const status = error instanceof AdminApiError ? error.status : null
  return json({ error: adminErrorMessage(error, '블로그 요청을 처리하지 못했습니다.'), pending: status === 404 }, status === 409 || status === 422 ? 422 : 502)
}

/** /ops/blog.json — GET 목록, POST {action: save, id?, status, post}. 로그인한 요청만 운영 API로 넘긴다. */
export function createBlogHandler(dependencies: Dependencies = {}) {
  const authenticate = dependencies.authenticate ?? isLoggedIn
  const call = dependencies.call ?? blogCall
  const list = dependencies.list ?? (() => readBlogPosts(call))

  return async (request: Request, url = new URL(request.url)): Promise<Response> => {
    if (!(await authenticate(request))) return json({ error: '로그인이 필요합니다.' }, 401)
    try {
      if (request.method === 'GET') return json({ posts: await list() })
      if (request.method !== 'POST') return json({ error: '지원하지 않는 요청입니다.' }, 405)
      if (!sameOrigin(request, url)) return json({ error: '같은 사이트에서만 보낼 수 있습니다.' }, 403)
      const input = (await request.json().catch(() => null)) as Record<string, unknown> | null
      if (!input || typeof input !== 'object') return json({ error: '요청 본문이 올바르지 않습니다.' }, 400)
      if (input.action !== 'save') return json({ error: '알 수 없는 요청입니다.' }, 400)
      if (input.status !== 'draft' && input.status !== 'published') return json({ error: '상태는 임시저장·게시 중 하나입니다.' }, 400)
      const checked = buildPostBody(input.post, input.status)
      if (!checked.ok) return json({ error: checked.error }, 422)
      let raw: unknown
      if (input.id === undefined || input.id === null || input.id === '') raw = await call('/blog/posts', { method: 'POST', body: checked.body })
      else {
        if (!isPostId(input.id)) return json({ error: '올바르지 않은 글입니다.' }, 400)
        raw = await call(`/blog/posts/${input.id}`, { method: 'PATCH', body: checked.body })
      }
      const post = parsePost(raw)
      return post ? json({ post }) : json({ error: '운영 API 응답 형식이 달라졌습니다.' }, 502)
    } catch (error) {
      return fail(error)
    }
  }
}

/** /ops/blog-image.json — 이미지 파일(본문 그대로)을 받아 형식·용량을 확인하고 운영 API(multipart)로 올려 주소를 돌려준다. */
export function createBlogImageHandler(dependencies: Dependencies = {}) {
  const authenticate = dependencies.authenticate ?? isLoggedIn
  const call = dependencies.call ?? blogCall

  return async (request: Request, url = new URL(request.url)): Promise<Response> => {
    if (!(await authenticate(request))) return json({ error: '로그인이 필요합니다.' }, 401)
    if (request.method !== 'POST') return json({ error: '지원하지 않는 요청입니다.' }, 405)
    if (!sameOrigin(request, url)) return json({ error: '같은 사이트에서만 보낼 수 있습니다.' }, 403)
    const type = (request.headers.get('content-type') ?? '').split(';')[0].trim().toLowerCase()
    if (!(IMAGE_TYPES as readonly string[]).includes(type)) return json({ error: '이미지는 PNG·JPEG·WebP만 올릴 수 있습니다.' }, 415)
    const bytes = new Uint8Array(await request.arrayBuffer())
    if (bytes.length === 0) return json({ error: '파일이 비어 있습니다.' }, 400)
    if (bytes.length > MAX_IMAGE_BYTES) return json({ error: '이미지는 2MB까지 올릴 수 있습니다.' }, 413)
    try {
      const form = new FormData()
      const ext = type === 'image/png' ? 'png' : type === 'image/webp' ? 'webp' : 'jpg'
      form.append('image', new Blob([bytes], { type }), `blog.${ext}`)
      const result = (await call('/blog-images', { method: 'POST', body: form })) as { url?: unknown }
      if (typeof result?.url !== 'string' || !/^https:\/\//.test(result.url)) return json({ error: '운영 API 응답 형식이 달라졌습니다.' }, 502)
      return json({ url: result.url })
    } catch (error) {
      return fail(error)
    }
  }
}

export const handleBlog = createBlogHandler()
export const handleBlogImage = createBlogImageHandler()

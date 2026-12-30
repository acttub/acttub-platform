/**
 * 웹 블로그 글쓰기(SOMA-834) — 운영 API `/v2/admin/blog/posts` 를 서버에서만 부른다(토큰은 브라우저로 나가지 않는다).
 * 호출 방식은 앱 광고 관리(app-ads.ts)와 같다.
 */
import { AdminApiError, adminFetch } from './admin-api'
import { IMAGE_ERRORS, IMAGE_TYPES, MAX_IMAGE_BYTES } from './app-ads'

export { IMAGE_TYPES, MAX_IMAGE_BYTES }

export const CATEGORIES = [
  { key: 'practice', label: '연습법' },
  { key: 'admissions', label: '입시' },
  { key: 'audition', label: '오디션' },
  { key: 'news', label: '소식' },
] as const
export type BlogCategory = (typeof CATEGORIES)[number]['key']
export const APP_CTAS = [
  { key: 'coaching', label: '코칭' },
  { key: 'reading', label: '리딩' },
  { key: 'challenge', label: '챌린지' },
  { key: 'none', label: '없음' },
] as const
export type BlogCta = (typeof APP_CTAS)[number]['key']
export type BlogStatus = 'draft' | 'published'
export const STATUS_LABEL: Record<BlogStatus, string> = { draft: '임시저장', published: '게시됨' }

export const LIMITS = { slug: 80, title: 120, summary: 160, body: 100_000 } as const
const SLUG = /^[a-z0-9]+(-[a-z0-9]+)*$/
export const PUBLIC_BASE = 'https://acttub.com/blog/'
export const PENDING = '운영 API에 블로그 경로가 아직 없습니다(서버 배포 전)'

export type BlogPost = {
  id: string
  slug: string
  title: string
  summary: string
  category: BlogCategory
  cover_image_url: string | null
  body_markdown: string
  app_cta: BlogCta
  status: BlogStatus
  published_at: string | null
  created_at: string | null
  updated_at: string | null
}

export const isSlug = (value: unknown): value is string => typeof value === 'string' && value.length <= LIMITS.slug && SLUG.test(value)
export const isPostId = (value: unknown): value is string => typeof value === 'string' && /^[0-9a-zA-Z-]{1,64}$/.test(value)
export const publicUrl = (slug: string): string => `${PUBLIC_BASE}${slug}`

const str = (value: unknown): string | null => (typeof value === 'string' ? value : null)
const oneOf = <T extends string>(list: readonly { key: T }[], value: unknown): T | null => list.find((item) => item.key === value)?.key ?? null

/** 운영 API 글 한 건을 읽는다. 모르는 모양이면 null. */
export function parsePost(raw: unknown): BlogPost | null {
  if (!raw || typeof raw !== 'object') return null
  const row = raw as Record<string, unknown>
  const id = row.id === undefined || row.id === null ? null : String(row.id)
  const slug = str(row.slug)
  const status = row.status === 'published' ? 'published' : row.status === 'draft' ? 'draft' : null
  if (!id || !slug || !status) return null
  return {
    id,
    slug,
    title: str(row.title) ?? '',
    summary: str(row.summary) ?? '',
    category: oneOf(CATEGORIES, row.category) ?? 'practice',
    cover_image_url: str(row.cover_image_url) || null,
    body_markdown: str(row.body_markdown) ?? '',
    app_cta: oneOf(APP_CTAS, row.app_cta) ?? 'none',
    status,
    published_at: str(row.published_at),
    created_at: str(row.created_at),
    updated_at: str(row.updated_at),
  }
}

export function parsePostList(raw: unknown): BlogPost[] | null {
  const items = raw && typeof raw === 'object' ? (raw as { items?: unknown }).items : null
  if (!Array.isArray(items)) return null
  const posts = items.map(parsePost).filter((post): post is BlogPost => post !== null)
  return posts.sort((a, b) => (b.updated_at ?? b.created_at ?? '').localeCompare(a.updated_at ?? a.created_at ?? ''))
}

export type Checked = { ok: true; body: Record<string, unknown> } | { ok: false; error: string }

/** 저장할 글 값을 검사해 운영 API 본문으로 만든다. 임시저장은 제목·주소만 필수, 게시는 전부 필수. */
export function buildPostBody(input: unknown, status: BlogStatus): Checked {
  if (!input || typeof input !== 'object') return { ok: false, error: '글 내용이 올바르지 않습니다.' }
  const value = input as Record<string, unknown>
  const title = typeof value.title === 'string' ? value.title.trim() : ''
  const summary = typeof value.summary === 'string' ? value.summary.trim() : ''
  const slug = typeof value.slug === 'string' ? value.slug.trim() : ''
  const body = typeof value.body_markdown === 'string' ? value.body_markdown : ''
  const category = oneOf(CATEGORIES, value.category)
  const cta = oneOf(APP_CTAS, value.app_cta ?? 'none')
  const cover = typeof value.cover_image_url === 'string' ? value.cover_image_url.trim() : ''

  if (!title) return { ok: false, error: '제목을 적어 주세요.' }
  if (title.length > LIMITS.title) return { ok: false, error: `제목은 ${LIMITS.title}자까지 쓸 수 있습니다.` }
  if (!slug) return { ok: false, error: '주소를 적어 주세요.' }
  if (!isSlug(slug)) return { ok: false, error: '주소는 영문 소문자·숫자·하이픈(-)만 쓸 수 있고 80자까지입니다. 예: monologue-practice' }
  if (!category) return { ok: false, error: '분류를 골라 주세요.' }
  if (!cta) return { ok: false, error: '글 끝 앱 버튼을 골라 주세요.' }
  if (summary.length > LIMITS.summary) return { ok: false, error: `검색 요약은 ${LIMITS.summary}자까지 쓸 수 있습니다.` }
  if (body.length > LIMITS.body) return { ok: false, error: '본문이 너무 깁니다.' }
  if (cover && !/^https:\/\/[^\s]+$/i.test(cover)) return { ok: false, error: '대표 이미지 주소가 올바르지 않습니다.' }
  if (status === 'published') {
    if (!summary) return { ok: false, error: '게시하려면 검색 요약을 적어 주세요.' }
    if (!body.trim()) return { ok: false, error: '게시하려면 본문을 적어 주세요.' }
  }
  return {
    ok: true,
    body: { slug, title, summary, category, cover_image_url: cover || null, body_markdown: body, app_cta: cta, status },
  }
}

// ─── 미리보기용 markdown (HTML 은 모두 이스케이프, 링크·이미지는 https 만) ─────────────

const escapeHtml = (text: string): string =>
  text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;')
const safeUrl = (url: string): string | null => (/^https?:\/\/[^\s"'<>]+$/i.test(url) ? url : null)

const emphasis = (html: string): string =>
  html.replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>').replace(/(^|[^*])\*([^*\n]+)\*/g, '$1<em>$2</em>')

/** 이미지와 링크를 한 번에 찾아 자리표(\0번호\0)로 빼 두고 끝에 되돌린다. 우리가 만든 태그를 다시 읽으면 속성이 깨진다. */
function inline(source: string): string {
  const tags: string[] = []
  const text = escapeHtml(source.replaceAll('\0', '')).replace(/!\[([^\]]*)\]\(([^)\s]+)\)|\[([^\]]+)\]\(([^)\s]+)\)/g, (_m, alt: string | undefined, src: string, label: string, link: string) => {
    const href = safeUrl((src ?? link).replace(/&amp;/g, '&'))
    if (!href) return alt ?? label
    tags.push(alt === undefined
      ? `<a href="${escapeHtml(href)}" target="_blank" rel="noopener noreferrer">${emphasis(label)}</a>`
      : `<img src="${escapeHtml(href)}" alt="${alt}">`)
    return `\0${tags.length - 1}\0`
  })
  return emphasis(text).replace(/\0(\d+)\0/g, (_m, index: string) => tags[Number(index)])
}

/** 제목(##·###)·목록(-·1.)·굵게·기울임·링크·이미지·문단만 지원한다. 그 밖의 HTML 은 글자 그대로 보인다. */
export function renderMarkdown(markdown: string): string {
  const blocks: string[] = []
  let list: { tag: 'ul' | 'ol'; items: string[] } | null = null
  let paragraph: string[] = []
  const flushParagraph = () => { if (paragraph.length) blocks.push(`<p>${paragraph.map(inline).join('<br>')}</p>`); paragraph = [] }
  const flushList = () => { if (list) blocks.push(`<${list.tag}>${list.items.map((item) => `<li>${inline(item)}</li>`).join('')}</${list.tag}>`); list = null }
  for (const line of markdown.replace(/\r\n?/g, '\n').split('\n')) {
    const heading = /^(#{1,3})\s+(.+)$/.exec(line)
    const bullet = /^\s*[-*]\s+(.+)$/.exec(line)
    const numbered = /^\s*\d+\.\s+(.+)$/.exec(line)
    if (heading) { flushParagraph(); flushList(); const level = Math.min(heading[1].length + 1, 4); blocks.push(`<h${level}>${inline(heading[2])}</h${level}>`) }
    else if (bullet || numbered) {
      flushParagraph()
      const tag = bullet ? 'ul' : 'ol'
      if (list && list.tag !== tag) flushList()
      list ??= { tag, items: [] }
      list.items.push((bullet ?? numbered)![1])
    } else if (!line.trim()) { flushParagraph(); flushList() }
    else { flushList(); paragraph.push(line) }
  }
  flushParagraph(); flushList()
  return blocks.join('\n')
}

// ─── 운영 API 호출(서버) ──────────────────────────────────────────────

export const blogCall = (path: string, init: { method?: string; body?: unknown } = {}, request?: typeof fetch, token?: string): Promise<unknown> =>
  adminFetch(path, {
    ...init, subject: '블로그', request, token,
    messages: { ...IMAGE_ERRORS, post_not_found: '글을 찾을 수 없습니다.', 404: PENDING, 409: '이미 쓰고 있는 주소입니다. 다른 주소로 바꿔 주세요.' },
  })

export async function readBlogPosts(call: typeof blogCall = blogCall): Promise<BlogPost[]> {
  const list = parsePostList(await call('/blog/posts'))
  if (!list) throw new AdminApiError('운영 API 응답 형식이 달라졌습니다.')
  return list
}

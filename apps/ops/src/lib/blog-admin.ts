/** 웹 블로그 글쓰기(SOMA-834). 운영 API `/v2/admin/blog/posts` 를 서버에서만 부른다(토큰은 브라우저로 나가지 않는다). */
import { z } from 'astro/zod'
import { api, check, refuse } from './admin-route'
import { APP_CTAS, CATEGORIES, isSlug, LIMITS, STATUS_LABEL } from './blog'
import { text } from './rows'
import { keyOf } from './schema'

const words = z.string().catch('')
const maybe = z.string().nullable().catch(null)
export const postId = z.string().regex(/^[0-9a-z-]{1,64}$/i)
export const status = keyOf(STATUS_LABEL)
export const post = z.object({
  id: postId,
  slug: z.string().min(1),
  status,
  title: words,
  summary: words,
  body_markdown: words,
  category: keyOf(CATEGORIES).catch('practice'),
  app_cta: keyOf(APP_CTAS).catch('none'),
  cover_image_url: z.string().min(1).nullable().catch(null),
  published_at: maybe,
  created_at: maybe,
  updated_at: maybe,
})
export type BlogPost = z.infer<typeof post>

const edited = (post: BlogPost): string => post.updated_at ?? post.created_at ?? ''
/** 모르는 모양의 글은 빼고, 최근에 고친 것부터 준다. */
const posts = z.object({ items: z.array(post.nullable().catch(null)) }).transform(({ items }) =>
  items.filter((post) => post !== null).sort((a, b) => edited(b).localeCompare(edited(a))))

export const blogApi = api('블로그', {
  post_not_found: '글을 찾을 수 없습니다.',
  404: '운영 API에 블로그 경로가 아직 없습니다(서버 배포 전)',
  409: '이미 쓰고 있는 주소입니다. 다른 주소로 바꿔 주세요.',
})
export const readBlogPosts = () => blogApi('/blog/posts', posts)

/** 저장할 글 값을 검사해 운영 API 본문으로 만든다. 임시저장은 제목·주소만 필수, 게시는 전부 필수. */
export function buildPostBody(input: unknown, status: BlogPost['status']) {
  if (!input || typeof input !== 'object') refuse(422, '글 내용이 올바르지 않습니다.')
  const raw = input as Record<string, unknown>
  const [title, summary, slug, cover] = ['title', 'summary', 'slug', 'cover_image_url'].map((name) => text(raw[name]) ?? '')
  const body = words.parse(raw.body_markdown)
  const category = keyOf(CATEGORIES).safeParse(raw.category).data
  const cta = keyOf(APP_CTAS).safeParse(raw.app_cta ?? 'none').data
  const publish = status === 'published'
  check([
    [!title, '제목을 적어 주세요.'],
    [title.length > LIMITS.title, `제목은 ${LIMITS.title}자까지 쓸 수 있습니다.`],
    [!slug, '주소를 적어 주세요.'],
    [!isSlug(slug), '주소는 영문 소문자·숫자·하이픈(-)만 쓸 수 있고 80자까지입니다. 예: monologue-practice'],
    [!category, '분류를 골라 주세요.'],
    [!cta, '글 끝 앱 버튼을 골라 주세요.'],
    [summary.length > LIMITS.summary, `검색 요약은 ${LIMITS.summary}자까지 쓸 수 있습니다.`],
    [body.length > LIMITS.body, '본문이 너무 깁니다.'],
    [cover && !/^https:\/\/[^\s]+$/i.test(cover), '대표 이미지 주소가 올바르지 않습니다.'],
    [publish && !summary, '게시하려면 검색 요약을 적어 주세요.'],
    [publish && !body.trim(), '게시하려면 본문을 적어 주세요.'],
  ])
  return { slug, title, summary, category, cover_image_url: cover || null, body_markdown: body, app_cta: cta, status }
}

/** 웹 블로그 글쓰기(SOMA-834). 운영 API `/v2/admin/blog/posts` 를 서버에서만 부른다(토큰은 브라우저로 나가지 않는다). */
import { z } from 'astro/zod'
import { api, parseForm } from './admin-route'
import { APP_CTAS, CATEGORIES, isSlug, LIMITS, STATUS_LABEL } from './blog'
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

const trimmed = z.string().trim().catch('')
const postInput = z.object({
  title: trimmed.pipe(z.string().min(1, '제목을 적어 주세요.').max(LIMITS.title, `제목은 ${LIMITS.title}자까지 쓸 수 있습니다.`)),
  slug: trimmed.pipe(z.string().min(1, '주소를 적어 주세요.'))
    .refine(isSlug, '주소는 영문 소문자·숫자·하이픈(-)만 쓸 수 있고 80자까지입니다. 예: monologue-practice'),
  category: keyOf(CATEGORIES, '분류를 골라 주세요.'),
  app_cta: z.preprocess((value) => value ?? 'none', keyOf(APP_CTAS, '글 끝 앱 버튼을 골라 주세요.')),
  summary: trimmed.pipe(z.string().max(LIMITS.summary, `검색 요약은 ${LIMITS.summary}자까지 쓸 수 있습니다.`)),
  body_markdown: words.pipe(z.string().max(LIMITS.body, '본문이 너무 깁니다.')),
  cover_image_url: trimmed.refine((url) => !url || /^https:\/\/[^\s]+$/i.test(url), '대표 이미지 주소가 올바르지 않습니다.'),
}, '글 내용이 올바르지 않습니다.')

// 게시 필수 안내는 표지까지 검사한 뒤에 한다. 본문 공백은 확인할 때만 걷어 낸다.
const published = postInput
  .refine((post) => post.summary, '게시하려면 검색 요약을 적어 주세요.')
  .refine((post) => post.body_markdown.trim(), '게시하려면 본문을 적어 주세요.')

export function buildPostBody(input: unknown, status: BlogPost['status']) {
  const { slug, title, summary, category, cover_image_url, body_markdown, app_cta } =
    parseForm(status === 'published' ? published : postInput, input)
  return { slug, title, summary, category, cover_image_url: cover_image_url || null, body_markdown, app_cta, status }
}

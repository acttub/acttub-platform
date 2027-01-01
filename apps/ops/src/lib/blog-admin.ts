/** 웹 블로그 글쓰기. 운영 API `/v2/admin/blog/posts` 를 서버에서만 부른다(토큰은 브라우저로 나가지 않는다). */
import { z } from 'astro/zod'
import { api, parseForm } from './admin-route'
import { APP_CTAS, CATEGORIES, isImageUrl, isSlug, LIMITS, NEEDED, SLUG_HELP, STATUS_LABEL } from './blog'
import { keyOf } from './schema'
import { josa } from './words'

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
  post_not_found: '이 글을 찾지 못했어요.',
  404: '운영 서버에 블로그가 아직 없어요.',
  409: '다른 글이 쓰고 있는 주소예요. 다른 주소로 바꿔 주세요.',
})
export const readBlogPosts = () => blogApi('/blog/posts', posts)

const trimmed = z.string().trim().catch('')
const needed = (name: keyof typeof NEEDED) => z.string().min(1, `${josa(NEEDED[name], '을', '를')} 적어 주세요.`)
const postInput = z.object({
  title: trimmed.pipe(needed('title').max(LIMITS.title, `제목은 ${LIMITS.title}자까지 쓸 수 있어요.`)),
  // 본문의 앞뒤 빈칸은 그대로 둔다. 비었는지 볼 때만 걷어 낸다.
  body_markdown: words.pipe(z.string().max(LIMITS.body, '본문이 너무 길어요.').refine((body) => body.trim(), '본문을 적어 주세요.')),
  summary: trimmed.pipe(needed('summary').max(LIMITS.summary, `검색에 보일 한 줄은 ${LIMITS.summary}자까지 쓸 수 있어요.`)),
  slug: trimmed.pipe(needed('slug')).refine(isSlug, SLUG_HELP),
  category: keyOf(CATEGORIES, '갈래를 골라 주세요.'),
  app_cta: z.preprocess((value) => value ?? 'none', keyOf(APP_CTAS, '글 끝의 버튼을 골라 주세요.')),
  cover_image_url: trimmed.refine((url) => !url || isImageUrl(url), '대표 그림을 다시 올려 주세요.').transform((url) => url || null),
}, '글 내용을 읽지 못했어요.')
export const buildPostBody = (input: unknown) => parseForm(postInput, input)

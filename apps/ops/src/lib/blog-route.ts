import { z } from 'astro/zod'
import { need, readImage, readJson, refuse, route } from './admin-route'
import { blogApi, buildPostBody, post, postId, readBlogPosts, status } from './blog-admin'

/** /ops/blog.json — 글 목록. */
export const GET = route('블로그', async () => ({ posts: await readBlogPosts() }))

/** /ops/blog.json {action: 'save', id?, status, post} — id 가 없거나 비었으면 새 글이다. */
export const POST = route('블로그', async ({ request }) => {
  const input = await readJson(request)
  if (input.action !== 'save') refuse(400, '알 수 없는 요청입니다.')
  const body = buildPostBody(input.post, need(status, input.status, '상태는 임시저장·게시 중 하나입니다.'))
  const [path, method] = (input.id ?? '') === '' ? ['/blog/posts', 'POST'] : [`/blog/posts/${need(postId, input.id, '올바르지 않은 글입니다.')}`, 'PATCH']
  return { post: await blogApi(path, post, { method, body }) }
})

/** /ops/blog-image.json — 그림을 운영 API 로 올리고 글에 넣을 주소를 돌려준다. */
export const postImage = route('블로그', async ({ request }) => {
  const { type, bytes } = await readImage(request)
  const form = new FormData()
  form.append('image', new Blob([bytes], { type }), `blog.${type.replace('image/', '').replace('jpeg', 'jpg')}`)
  return blogApi('/blog-images', z.object({ url: z.string().startsWith('https://') }), { method: 'POST', body: form })
})

import { z } from 'astro/zod'
import { need, readImage, readJson, route } from './admin-route'
import { isImageUrl } from './blog'
import { blogApi, buildPostBody, post, postId, status } from './blog-admin'

/** /ops/blog.json {id?, status, ...글} — id 가 비었으면 새 글이다. */
export const POST = route('블로그', async ({ request }) => {
  const sent = await readJson(request)
  const to = need(status, sent.status, '다시 눌러 주세요.')
  const [path, method] = (sent.id ?? '') === '' ? ['/blog/posts', 'POST'] : [`/blog/posts/${need(postId, sent.id, '이 글을 찾지 못했어요.')}`, 'PATCH']
  return { post: await blogApi(path, post, { method, body: { ...buildPostBody(sent), status: to } }) }
})

/** /ops/blog-image.json — 그림을 운영 API 로 올리고 글에 넣을 주소를 돌려준다. */
export const postImage = route('블로그', async ({ request }) => {
  const { type, bytes } = await readImage(request)
  const form = new FormData()
  form.append('image', new Blob([bytes], { type }), `blog.${type.replace('image/', '').replace('jpeg', 'jpg')}`)
  return blogApi('/blog-images', z.object({ url: z.string().refine(isImageUrl) }), { method: 'POST', body: form })
})

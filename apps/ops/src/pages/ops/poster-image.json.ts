/** 공지에 넣을 그림을 올린다. */
import { readImage, route } from '../../lib/admin-route'
import { uploadPosterImage } from '../../lib/posters'

export const POST = route('공지', async ({ request }) => {
  const { type, bytes } = await readImage(request)
  return uploadPosterImage(type, bytes)
})

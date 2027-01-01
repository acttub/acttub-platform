/** 공지를 만들고 고치고, 켜고 끈다. 켜고 끄기는 되돌릴 수 있어 묻지 않고 바로 한다. */
import { readJson, route, type Done } from '../../lib/admin-route'
import { savePoster, turnPoster } from '../../lib/posters'

export const POST = route('공지', async ({ request }): Promise<Done> => {
  const sent = await readJson(request)
  return 'title' in sent ? savePoster(sent) : turnPoster(sent)
})

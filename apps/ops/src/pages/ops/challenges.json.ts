/** 챌린지를 열거나 앱에서 숨긴다. 숨긴 것은 되돌릴 수 있어 묻지 않고 바로 한다. */
import { readJson, route, type Done } from '../../lib/admin-route'
import { moderateChallenge, openChallenge } from '../../lib/challenges'

export const POST = route('챌린지', async ({ request }): Promise<Done> => {
  const sent = await readJson(request)
  return 'id' in sent ? moderateChallenge(sent) : openChallenge(sent)
})

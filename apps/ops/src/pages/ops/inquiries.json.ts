/** 문의를 닫거나 다시 연다. 서로 되돌릴 수 있어 묻지 않고 바로 한다. */
import { z } from 'astro/zod'
import { need, readJson, route, type Done } from '../../lib/admin-route'
import { setInquiry } from '../../lib/inquiries'
import { id } from '../../lib/schema'

const body = z.object({ id, status: z.enum(['open', 'closed']) })
export const POST = route('문의', async ({ request }): Promise<Done> => {
  const sent = need(body, await readJson(request), '보낸 값이 올바르지 않아요. 화면을 새로 열어 주세요.')
  await setInquiry(sent.id, sent.status)
  return sent.status === 'closed'
    ? { done: '문의를 닫았어요', undo: { id: sent.id, status: 'open' }, go: '/ops/inquiries' }
    : { done: '문의를 다시 열었어요', go: `/ops/inquiries?id=${sent.id}` }
})

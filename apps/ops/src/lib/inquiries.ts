/** 배우가 보낸 문의. 답은 메일로 하고 여기서는 닫거나 다시 연다. */
import { z } from 'astro/zod'
import { api } from './admin-route'
import { id, time } from './schema'

export const CATEGORIES: Record<string, string> = {
  account: '계정', billing: '결제', refund: '환불', usage: '사용 방법', bug: '오류', report: '신고', feedback: '의견', other: '그 밖',
}
export const categoryOf = (key: string): string => CATEGORIES[key] ?? '그 밖'

const inquiry = z.object({
  id, category: z.string(), email: z.string(), body: z.string(), user_id: z.string().nullish(), client: z.string().nullish(), status: z.enum(['open', 'closed']), created_at: time,
})
export type Inquiry = z.infer<typeof inquiry>
const page = z.object({ inquiries: z.array(inquiry) })
/** 한 번에 가장 많이 받는 수. 이만큼 오면 더 있을 수 있다. */
export const INQUIRY_LIMIT = 200

const call = api('문의', { inquiry_not_found: '이 문의가 없어요. 목록을 다시 불러와 주세요.' })
export const readInquiries = async (status: 'open' | 'closed'): Promise<Inquiry[]> =>
  (await call('/support/inquiries', page, { query: { status, limit: INQUIRY_LIMIT }, timeoutMs: 5_000 })).inquiries
export const setInquiry = (key: string, status: 'open' | 'closed') => call(`/support/inquiries/${key}`, inquiry, { method: 'PATCH', body: { status } })

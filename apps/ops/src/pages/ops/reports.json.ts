/** 신고 판정. 한 번 정하면 되돌릴 수 없어 화면이 먼저 묻는다. */
import { readJson, route, type Done } from '../../lib/admin-route'
import { resolveReports } from '../../lib/reports'

export const POST = route('신고', async ({ request }): Promise<Done> => {
  const { ids, ...body } = await readJson(request)
  return { done: await resolveReports({ ...body, ids: String(ids).split(',') }), go: '/ops/reports' }
})

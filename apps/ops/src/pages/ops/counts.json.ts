/** 메뉴에 적는 수: 판정을 기다리는 신고(대상마다 하나)와 답하지 않은 문의. 못 읽은 쪽은 null 이다. */
import type { APIRoute } from 'astro'
import { readInquiries } from '../../lib/inquiries'
import { readReports, toCases } from '../../lib/reports'

export const GET: APIRoute = async () => {
  const [reports, inquiries] = await Promise.allSettled([readReports('received').then(({ reports }) => toCases(reports).length), readInquiries('open').then((rows) => rows.length)])
  const known = (result: PromiseSettledResult<number>) => (result.status === 'fulfilled' ? result.value : null)
  return Response.json({ reports: known(reports), inquiries: known(inquiries) })
}

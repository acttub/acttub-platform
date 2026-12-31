/**
 * 연 화면이 "새로 열 때가 됐나"만 물어보는 곳. 지표를 여기로 흘리지 않는다. 두 가지를 답한다.
 * - `page` 가 있으면: 그 화면을 뒤에서 새로 그린 것이 있나(page-memory.ts)
 * - 없으면: 저장본의 수집 시각. 화면이 30초마다 물어 그릴 때와 달라졌으면 다시 연다(ops-refresh.ts). 읽기는 화면과 같은
 *   캐시를 쓴다(snapshot-source.ts).
 */
import type { APIRoute } from 'astro'
import { redrawn } from '../../lib/page-memory'
import { readStoredSnapshot } from '../../lib/snapshot-source'

export const GET: APIRoute = async ({ url: { searchParams } }) => {
  const page = searchParams.get('page')
  if (page) return Response.json({ changed: await redrawn(page, searchParams.get('drawn')) })
  const generated_at = await readStoredSnapshot().then((snapshot) => snapshot.generated_at, () => null)
  // 못 읽으면 502 로 둔다. 화면은 조용히 넘기고 다음 주기에 다시 묻는다. 낡은 값을 최신인 척 주면 화면이 영영 안 바뀐다.
  return typeof generated_at === 'string' ? Response.json({ generated_at }) : new Response(null, { status: 502 })
}

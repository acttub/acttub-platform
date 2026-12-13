/**
 * /ops 화면이 30초마다 "새 스냅샷이 올라왔나"만 물어보는 곳.
 *
 * 지표를 여기로 흘리지 않는다 — 수집 시각 하나만 돌려준다. 화면은 이 값이
 * 렌더 당시와 달라졌을 때만 스스로 새로고침한다.
 */
import type { APIRoute } from 'astro'
import { isLoggedIn } from '../../lib/admin-auth'
import { readBranchSnapshotCached } from '../../lib/snapshot-source'

export const prerender = false

const noStore = { 'Cache-Control': 'private, no-store' }

// 저장본 읽기는 화면과 같은 캐시를 쓴다(SOMA-752). 15초 안이면 GitHub 에 묻지 않고,
// 그 뒤엔 ETag 로 바뀌었는지만 묻는다 — 예전처럼 30초마다 180KB 를 받아 풀지 않는다.
async function readSnapshot() {
  return (await readBranchSnapshotCached()) as { generated_at?: unknown }
}

export const GET: APIRoute = async ({ request }) => {
  if (!(await isLoggedIn(request))) {
    return new Response(null, { status: 401, headers: noStore })
  }

  try {
    const snapshot = await readSnapshot()
    if (typeof snapshot.generated_at !== 'string') {
      throw new Error('스냅샷에 generated_at 이 없음')
    }
    return Response.json({ generated_at: snapshot.generated_at }, { headers: noStore })
  } catch {
    // 못 읽으면 502 로 둔다. 화면은 조용히 넘기고 다음 주기에 다시 묻는다 —
    // 여기서 낡은 값을 최신인 척 돌려주면 화면이 영영 안 바뀐다.
    return new Response(null, { status: 502, headers: noStore })
  }
}

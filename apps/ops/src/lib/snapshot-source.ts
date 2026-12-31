/**
 * 수집기와 주고받는 곳. 수집기는 15분마다 데이터 저장소(acttub/ops)의 `ops-data` 브랜치에 저장본을 쓴다.
 *
 * 토큰(`GITHUB_TOKEN`)은 **그 저장소의 Contents 읽기·쓰기 하나만** 갖는 fine-grained PAT 여야 한다. /ops 로그인이 뚫려도 피해가
 * 그 저장소 파일에서 멈추게 하는 것이 이 제약의 목적이다. 여기서 쓰는 두 브랜치는 배포를 만들지 않는다.
 */
import { gunzipSync } from 'node:zlib'
import { env, requireEnv } from './env'
import type { Snapshot } from './ops-data'
import { sharedRead } from './shared-read'

/** GitHub Contents API. 답이 없으면 10초에 끊어, 기다리던 화면이 함께 멈추지 않게 한다. */
const gitHub = (path: string, { headers, ...init }: { headers?: Record<string, string>; method?: string; body?: string } = {}) =>
  fetch(`https://api.github.com/repos/acttub/ops/contents/${path}`, {
    ...init,
    headers: {
      Authorization: `Bearer ${requireEnv('GITHUB_TOKEN')}`,
      Accept: 'application/vnd.github+json',
      'X-GitHub-Api-Version': '2022-11-28',
      'User-Agent': 'acttub-ops',
      ...headers,
    },
    signal: AbortSignal.timeout(10_000),
  })

const FILE = 'src/data/ops-snapshot.json.gz'
const stored = sharedRead<{ etag: string | null; snapshot: Snapshot }>(async (last) => {
  // 기본 형식은 1MB 를 넘는 파일의 내용을 비워 준다. 원본 그대로 받으면 100MB 까지 온다.
  const headers = { Accept: 'application/vnd.github.raw+json', ...(last?.etag && { 'If-None-Match': last.etag }) }
  const response = await gitHub(`${FILE}?ref=ops-data`, { headers })
  if (response.status === 304 && last) return last
  if (!response.ok) throw new Error(`GitHub 읽기 실패 (${response.status}): ${FILE}`)
  return { etag: response.headers.get('etag'), snapshot: JSON.parse(gunzipSync(await response.arrayBuffer()).toString()) }
}, 15_000)

/** 저장본. 15초가 지나면 ETag 로 「바뀌었나」만 묻는다. */
export const readStoredSnapshot = async (): Promise<Snapshot> => (await stored()).snapshot

/** 지금 모으라고 한다. 수집기 주소가 없는 곳에서는 저장소에 요청 파일을 적는다. */
export async function requestCollect(): Promise<boolean> {
  const [url, secret] = [env('OPS_COLLECT_URL'), env('OPS_TRIGGER_SECRET')]
  try {
    if (url && secret) {
      return (await fetch(url, { method: 'POST', headers: { 'X-Ops-Secret': secret }, redirect: 'error', signal: AbortSignal.timeout(5_000) })).ok
    }
    // 있던 파일을 바꿔 쓰려면 지금 sha 를 함께 보내야 한다.
    const [path, branch] = ['ops/refresh-request.json', 'ops-inbox']
    const old = await gitHub(`${path}?ref=${branch}`)
    if (!old.ok && old.status !== 404) return false
    const content = Buffer.from(JSON.stringify({ requested_at: new Date().toISOString() }, null, 2) + '\n').toString('base64')
    const body = JSON.stringify({ message: '리롤 요청', content, sha: old.ok ? (await old.json()).sha : undefined, branch })
    return (await gitHub(path, { method: 'PUT', body, headers: { 'Content-Type': 'application/json' } })).ok
  } catch {
    return false
  }
}

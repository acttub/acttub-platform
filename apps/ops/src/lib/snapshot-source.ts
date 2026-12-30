/**
 * `ops-data` 브랜치의 저장본(ops-snapshot.json.gz)을 읽는 곳 하나.
 *
 * 예전엔 화면 요청마다, 그리고 개요의 30초 확인(/ops/latest.json)마다 GitHub Contents API 에서
 * 압축 180KB 를 통째로 받아 풀고 파싱했다(요청당 0.3~0.5초, SOMA-752). 저장본은 수집기가
 * 15분마다 한 번 바꾸므로 매번 받을 이유가 없다.
 *
 * - 한 인스턴스 안에서 `FRESH_MS` 동안은 GitHub 에 묻지 않고 파싱해 둔 값을 그대로 쓴다.
 * - 그 뒤엔 ETag 로 "바뀌었나"만 묻는다. 304 면 본문 없이 끝나고 파싱도 다시 안 한다.
 * - 동시에 들어온 요청은 진행 중인 읽기 하나를 같이 기다린다.
 * - 화면 코드가 받은 객체를 고쳐도(옛 광고 계정 합산 등) 다음 요청에 번지지 않게 매번 복사본을 준다.
 * - 읽기가 실패하면 캐시를 버리지 않고 오류를 그대로 던진다 — 낡은 값을 최신인 척 주지 않는다
 *   (화면은 이미 있는 "저장소를 못 읽음" 경로로 간다).
 */
import { Buffer } from 'node:buffer'
import { gunzipSync } from 'node:zlib'
import { contentsUrl, gitHubFetch, GitHubReadError, readFile } from './github-write'

export const SNAPSHOT_FRESH_MS = 15_000

const GZ_PATH = 'src/data/ops-snapshot.json.gz'
const JSON_PATH = 'src/data/ops-snapshot.json'
const REF = 'ops-data'

type Cached = { at: number; etag: string | null; value: any }
let cache: Cached | null = null
let inflight: Promise<any> | null = null

type Deps = {
  fetch?: typeof fetch
  now?: () => number
}

async function fetchSnapshot(deps: Deps): Promise<any> {
  const now = deps.now ?? Date.now
  // 기본 형식은 1MB 를 넘는 파일의 내용을 비워 준다. 원본 그대로 받으면 100MB 까지 온다.
  const headers: Record<string, string> = { Accept: 'application/vnd.github.raw+json', ...(cache?.etag && { 'If-None-Match': cache.etag }) }
  const res = await gitHubFetch(contentsUrl(GZ_PATH, REF), { headers }, deps.fetch)
  if (res.status === 304 && cache) {
    cache = { ...cache, at: now() }
    return cache.value
  }
  if (res.status === 404) {
    // gz 가 없던 시절의 평문 저장본. 화석 폴백이라 캐시하지 않는다.
    const { text } = await readFile(JSON_PATH, REF)
    return JSON.parse(text)
  }
  if (!res.ok) throw new GitHubReadError(res.status, GZ_PATH)
  const value = JSON.parse(gunzipSync(Buffer.from(await res.arrayBuffer())).toString('utf8'))
  cache = { at: now(), etag: res.headers.get('etag'), value }
  return value
}

export async function readBranchSnapshotCached(deps: Deps = {}): Promise<any> {
  const now = deps.now ?? Date.now
  if (cache && now() - cache.at < SNAPSHOT_FRESH_MS) return structuredClone(cache.value)
  if (!inflight) {
    inflight = fetchSnapshot(deps).finally(() => {
      inflight = null
    })
  }
  return structuredClone(await inflight)
}

/** 테스트 전용. */
export function resetSnapshotCacheForTest() {
  cache = null
  inflight = null
}

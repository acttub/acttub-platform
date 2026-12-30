/**
 * GitHub Contents API 로 파일 하나를 읽고 쓴다.
 *
 * 토큰(`GITHUB_TOKEN`)은 **데이터 저장소의 Contents 읽기·쓰기 하나만** 갖는 fine-grained PAT
 * 여야 한다. 다른 권한(Administration, Workflows, 다른 레포)을 주지 않는다 — /ops 로그인이
 * 뚫렸을 때 피해가 "그 레포 파일이 바뀐다"에서 멈추게 하는 것이 이 제약의 목적이다.
 *
 * 기본 브랜치는 main 이고, 읽기·쓰기 함수는 `ref` 로 다른 브랜치를 고를 수 있다.
 * /ops 가 쓰는 `ops-data`(스냅샷)·`ops-inbox`(리롤 요청)는 배포를 만들지 않는
 * 데이터 브랜치다 — 레포 경계는 그대로고 브랜치만 늘어난다.
 *
 * ⚠️ 어느 저장소를 볼지는 `OPS_DATA_OWNER`/`OPS_DATA_REPO` 로 정한다. 기본값은 이 레포
 * (acttub/ops)이고, **수집기가 아직 coo001.com 에 밀고 있는 동안에는 두 값을
 * `coo001`/`coo001.com` 으로 둬야 화면에 숫자가 뜬다.** 옮기는 순서는 README 참고.
 * 값을 상수로 굳히지 않고 호출마다 읽는 이유는 env.ts 주석과 같다.
 */

import { Buffer } from 'node:buffer'
import { env, requireEnv } from './env'

const BRANCH = 'main'

const owner = () => env('OPS_DATA_OWNER') || 'acttub'
const repo = () => env('OPS_DATA_REPO') || 'ops'

export const GITHUB_TIMEOUT_MS = 10_000

/** GitHub 요청은 모두 여기를 지난다. 답이 없으면 10초에 끊어, 기다리던 화면이 함께 멈추지 않게 한다. */
export const gitHubFetch = (url: string, init: { method?: string; body?: string; headers?: Record<string, string> } = {}, doFetch: typeof fetch = fetch) =>
  doFetch(url, { ...init, headers: { ...headers(), ...init.headers }, signal: AbortSignal.timeout(GITHUB_TIMEOUT_MS) })

function headers() {
  const token = requireEnv('GITHUB_TOKEN')
  return {
    Authorization: `Bearer ${token}`,
    Accept: 'application/vnd.github+json',
    'X-GitHub-Api-Version': '2022-11-28',
    'User-Agent': 'acttub-ops',
  }
}

export const contentsUrl = (path: string, ref: string = BRANCH) =>
  `https://api.github.com/repos/${owner()}/${repo()}/contents/${path}?ref=${encodeURIComponent(ref)}`

export async function readFile(
  path: string,
  ref: string = BRANCH
): Promise<{ text: string; sha: string }> {
  const { bytes, sha } = await readBinaryFile(path, ref)
  return { text: bytes.toString('utf8'), sha }
}

export class GitHubReadError extends Error {
  constructor(
    public status: number,
    public path: string
  ) {
    super(`GitHub 읽기 실패 (${status}): ${path}`)
    this.name = 'GitHubReadError'
  }
}

/** gzip·이미지처럼 UTF-8 텍스트가 아닌 파일을 원래 바이트 그대로 읽는다. */
export async function readBinaryFile(
  path: string,
  ref: string = BRANCH
): Promise<{ bytes: Buffer; sha: string }> {
  const res = await gitHubFetch(contentsUrl(path, ref))
  if (!res.ok) {
    throw new GitHubReadError(res.status, path)
  }
  const json = (await res.json()) as { content: string; sha: string }
  return {
    bytes: Buffer.from(json.content.replace(/\n/g, ''), 'base64'),
    sha: json.sha,
  }
}

/** 파일이 있으면 sha 를, 없으면 undefined 를 준다. 덮어쓰기 전에 필요하다. */
export async function shaOf(
  path: string,
  ref: string = BRANCH
): Promise<string | undefined> {
  const res = await gitHubFetch(contentsUrl(path, ref))
  if (res.status === 404) return undefined
  if (!res.ok) throw new Error(`GitHub 조회 실패 (${res.status}): ${path}`)
  const json = (await res.json()) as { sha?: string }
  return json.sha
}

/**
 * sha 를 주면 수정, 없으면 새 파일 생성이다 (GitHub API 규칙).
 *
 * /ops 에서 쓰는 곳은 리롤 요청(`ops-inbox` 브랜치의 refresh-request.json) 하나뿐이다.
 * coo001.com 시절 같이 있던 목록·삭제·이미지 업로드는 /admin 전용이라 안 가져왔다 —
 * 토큰이 할 수 있는 일을 줄여 두는 편이 낫다.
 */
export async function writeFile(
  path: string,
  text: string,
  sha: string | undefined,
  message: string,
  ref: string = BRANCH
): Promise<void> {
  const bytes = new TextEncoder().encode(text)
  let bin = ''
  for (const b of bytes) bin += String.fromCharCode(b)
  const res = await gitHubFetch(
    `https://api.github.com/repos/${owner()}/${repo()}/contents/${path}`,
    {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        message,
        content: btoa(bin),
        sha,
        branch: ref,
      }),
    }
  )
  if (!res.ok) {
    const body = await res.text()
    throw new Error(`GitHub 쓰기 실패 (${res.status}): ${body.slice(0, 200)}`)
  }
}

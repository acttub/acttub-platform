import { beforeEach, describe, expect, it } from 'vitest'
import { gzipSync } from 'node:zlib'
import { readBranchSnapshotCached, resetSnapshotCacheForTest, SNAPSHOT_FRESH_MS } from './snapshot-source'

process.env.GITHUB_TOKEN = 'test-token'

function body(value: unknown) {
  return { content: gzipSync(Buffer.from(JSON.stringify(value))).toString('base64').replace(/(.{60})/g, '$1\n') }
}

function fakeGitHub() {
  const calls: Array<Record<string, string>> = []
  let current: any = { generated_at: 'a', sections: { core: { ok: true } } }
  let etag = '"v1"'
  const fetchFn = (async (_url: string, init: any) => {
    calls.push(init.headers)
    if (init.headers['If-None-Match'] === etag) return new Response(null, { status: 304 })
    return new Response(JSON.stringify(body(current)), { status: 200, headers: { etag } })
  }) as unknown as typeof fetch
  return {
    calls,
    fetchFn,
    publish(next: any, nextEtag: string) { current = next; etag = nextEtag },
  }
}

describe('readBranchSnapshotCached', () => {
  beforeEach(() => resetSnapshotCacheForTest())

  it('15초 안에는 GitHub 에 다시 묻지 않는다', async () => {
    const gh = fakeGitHub()
    let t = 1_000
    const deps = { fetch: gh.fetchFn, now: () => t }
    expect((await readBranchSnapshotCached(deps)).generated_at).toBe('a')
    t += SNAPSHOT_FRESH_MS - 1
    await readBranchSnapshotCached(deps)
    expect(gh.calls).toHaveLength(1)
  })

  it('15초가 지나면 ETag 로 묻고, 304 면 이전 값을 쓴다', async () => {
    const gh = fakeGitHub()
    let t = 1_000
    const deps = { fetch: gh.fetchFn, now: () => t }
    await readBranchSnapshotCached(deps)
    t += SNAPSHOT_FRESH_MS
    expect((await readBranchSnapshotCached(deps)).generated_at).toBe('a')
    expect(gh.calls).toHaveLength(2)
    expect(gh.calls[1]['If-None-Match']).toBe('"v1"')
  })

  it('저장본이 바뀌면 새 값을 받는다', async () => {
    const gh = fakeGitHub()
    let t = 1_000
    const deps = { fetch: gh.fetchFn, now: () => t }
    await readBranchSnapshotCached(deps)
    gh.publish({ generated_at: 'b', sections: {} }, '"v2"')
    t += SNAPSHOT_FRESH_MS
    expect((await readBranchSnapshotCached(deps)).generated_at).toBe('b')
  })

  it('받은 객체를 고쳐도 다음 요청 값은 그대로다', async () => {
    const gh = fakeGitHub()
    const deps = { fetch: gh.fetchFn, now: () => 1_000 }
    const first = await readBranchSnapshotCached(deps)
    first.sections.core.ok = false
    first.generated_at = 'mutated'
    const second = await readBranchSnapshotCached(deps)
    expect(second.generated_at).toBe('a')
    expect(second.sections.core.ok).toBe(true)
  })

  it('동시에 들어온 요청은 한 번만 받는다', async () => {
    const gh = fakeGitHub()
    const deps = { fetch: gh.fetchFn, now: () => 1_000 }
    await Promise.all([readBranchSnapshotCached(deps), readBranchSnapshotCached(deps), readBranchSnapshotCached(deps)])
    expect(gh.calls).toHaveLength(1)
  })

  it('GitHub 가 실패하면 오류를 던진다(낡은 값을 최신인 척 주지 않는다)', async () => {
    const deps = { fetch: (async () => new Response('x', { status: 500 })) as unknown as typeof fetch, now: () => 1_000 }
    await expect(readBranchSnapshotCached(deps)).rejects.toThrow('500')
  })
})

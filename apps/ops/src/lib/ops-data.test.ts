import { gzipSync } from 'node:zlib'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { buildAlarms, coreSourceLabel, EXPECTED_SECTIONS, isCoreHidden, runLiveProbes, teamActors, type Snapshot } from './ops-data'

afterEach(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

describe('coreSourceLabel', () => {
  it('운영 API 출처를 표시한다', () => {
    expect(coreSourceLabel({ source: 'admin-api' })).toBe('운영 API 집계')
  })

  it('백업 덤프와 KST 기준 시각을 표시한다', () => {
    expect(coreSourceLabel({ source: 'backup', as_of: '2026-09-08T04:00+09:00' })).toBe(
      '백업 덤프 집계 · 9/8 04:00 기준'
    )
  })

  it('그 외 출처를 운영 DB 직접 집계로 표시한다', () => {
    expect(coreSourceLabel({ source: 'rds' })).toBe('운영 DB 직접 집계')
  })
})

describe('buildAlarms', () => {
  const healthy = (extra: Snapshot['sections'] = {}): Snapshot => ({
    generated_at: '2026-09-26T00:18:30+09:00',
    sections: { ...Object.fromEntries(EXPECTED_SECTIONS.map((name) => [name, { ok: true, error: null, data: {} }])), ...extra },
  })

  it('들어와야 할 구역이 다 있으면 경보가 없다 — 수집을 그만둔 구역(Jira·Amplitude·AWS 비용 등)은 기다리지 않는다', () => {
    expect(buildAlarms(healthy(), null)).toEqual([])
  })

  it('빠진 구역, 곧 끝나는 토큰, 최근 24시간 실패, 옛 스냅샷을 알린다', () => {
    const alarms = buildAlarms(healthy({
      seo: { ok: false, error: '실패', data: null },
      tokens: { ok: true, error: null, data: { items: [{ name: '느긋', days_remaining: 90, urgent: false }, { name: 'GitHub', days_remaining: 3, urgent: true }] } },
      core: { ok: true, error: null, data: { operations: [{ kind: 'analysis', status: 'failed', h24: 2 }, { kind: 'coach', status: 'failed', h24: 0 }, { kind: 'coach', status: 'running', h24: 5 }] } },
    }), 'GitHub 503')
    expect(alarms).toEqual(['GitHub 3일 남음', 'AI analysis 실패 2건 (최근 24시간)', '스냅샷을 저장소에서 못 읽음', 'seo 미연결'])
  })

  it('바깥 확인을 돌린 화면은 응답 이상과 동의 문서 실패도 알린다', () => {
    const domain = (status: number | null) => ({ label: 'x', url: 'https://x.test/', status, ms: 1, error: null })
    expect(buildAlarms(healthy(), null, { domains: [domain(200), domain(503), domain(null)], consents: { error: true } }))
      .toEqual(['응답 이상 2곳', '동의 문서 조회 실패'])
  })
})

it('팀 배우 목록은 OPS_TEAM_ACTORS 에서 16진 8자리만 소문자로 읽는다', () => {
  vi.stubEnv('OPS_TEAM_ACTORS', JSON.stringify({ actors: [
    { actor: 'BBBBBBBB', who: '테스트' }, { actor: 'aaaaaaaa', who: '테스트' }, { actor: '배우 가명아님', who: '테스트' },
  ] }))
  expect(teamActors()).toEqual(['aaaaaaaa', 'bbbbbbbb'])
  vi.stubEnv('OPS_TEAM_ACTORS', '{"actors":[]}')
  expect(teamActors()).toEqual([])
  vi.stubEnv('OPS_TEAM_ACTORS', '')
  expect(() => teamActors()).toThrow('OPS_TEAM_ACTORS')
})

describe('readSnapshot', () => {
  const metrics = [{ label: '가입자', total_real: 2 }]
  const backup = { source: 'backup', as_of: '2026-09-25T04:00+09:00', metrics }
  const live = { source: 'live', as_of: '2026-09-26T01:50+09:00', metrics: [{ label: '가입자', total_real: 1 }] }
  const HIDDEN = { ok: false, error: '팀 제외 목록이 백업 집계에 반영되지 않아 코어 지표를 표시하지 않습니다', error_code: 'core_team_actor_exclusion_mismatch', data: null }
  const app = { ok: true, error: null, data: { x: 1 } }
  const stored = (core: object = backup) => new Response(gzipSync(JSON.stringify({
    generated_at: '2026-09-26T16:00:00+09:00', sections: { core: { ok: true, error: null, data: core }, app },
  })))

  beforeEach(() => vi.resetModules()) // 직전에 읽은 값이 모듈에 남아 있다

  /** 저장본(GitHub)과 운영 API 가 이렇게 답할 때 화면이 받는 것. `api` 를 비우면 토큰이 없는 서버다. */
  async function open({ gitHub = () => stored(), api, team = [], core }: {
    gitHub?: () => Response | Promise<Response>; api?: () => Response | Promise<Response>; team?: string[]; core?: boolean
  }) {
    vi.stubEnv('GITHUB_TOKEN', 'token')
    vi.stubEnv('ACTTUB_ADMIN_TOKEN', api ? 'token' : '')
    vi.stubEnv('OPS_TEAM_ACTORS', JSON.stringify({ actors: team.map((actor) => ({ actor, who: '테스트' })) }))
    const asked: string[] = []
    vi.stubGlobal('fetch', async (url: string | URL) => {
      asked.push(String(url))
      return String(url).startsWith('https://api.github.com/') ? gitHub() : api!()
    })
    const reading = (await import('./ops-data')).readSnapshot({ core })
    const askedAtOnce = [...asked]
    return { ...(await reading), asked, askedAtOnce }
  }
  const coreOf = async (options: Parameters<typeof open>[0]) => (await open(options)).snapshot.sections.core

  it.each([
    ['그때 뺀 팀이 지금 목록과 같다', { excluded_actors: ['aaaaaaaa'] }, ['aaaaaaaa']],
    ['대소문자와 중복은 같은 것으로 본다', { excluded_actors: ['AAAAAAAA', 'aaaaaaaa'] }, ['aaaaaaaa', 'AAAAAAAA']],
    ['저장된 live 도 목록이 맞으면 쓴다', { source: 'live', excluded_actors: ['aaaaaaaa'] }, ['aaaaaaaa']],
    ['목록을 적지 않은 옛 백업은 지금 팀이 비어 있으면 쓴다', {}, []],
  ])('저장본의 코어를 쓴다: %s', async (_why, data, team) => {
    expect(await coreOf({ gitHub: () => stored({ ...backup, ...data }), team })).toEqual({ ok: true, error: null, data: { ...backup, ...data } })
  })

  it.each([
    ['목록을 적지 않은 옛 백업인데 지금 팀이 있다', {}, ['aaaaaaaa']],
    ['지금 목록에 배우가 늘었다', { excluded_actors: ['aaaaaaaa'] }, ['aaaaaaaa', 'bbbbbbbb']],
    ['지금 목록에서 배우가 빠졌다', { excluded_actors: ['aaaaaaaa', 'bbbbbbbb'] }, ['aaaaaaaa']],
    ['가명이 아닌 것이 적혀 있다', { excluded_actors: ['not-an-actor'] }, []],
    ['목록이 아니라 글이 적혀 있다', { excluded_actors: 'aaaaaaaa' }, []],
    ['빈 값이 적혀 있다', { excluded_actors: null }, []],
    ['저장된 live 에 목록이 없다', { source: 'live' }, ['aaaaaaaa']],
    ['저장된 live 의 목록이 다르다', { source: 'live', excluded_actors: ['bbbbbbbb'] }, ['aaaaaaaa']],
    ['저장된 admin-api 에 목록이 없다', { source: 'admin-api' }, ['aaaaaaaa']],
    ['저장된 rds 에 목록이 없다', { source: 'rds' }, ['aaaaaaaa']],
  ])('일부만 빼지 않고 코어 전체를 숨긴다: %s', async (_why, data, team) => {
    const { snapshot } = await open({ gitHub: () => stored({ ...backup, ...data }), team })
    expect(snapshot.sections.core).toEqual(HIDDEN)
    expect(isCoreHidden(snapshot)).toBe(true)
  })

  it('코어 수집이 실패한 것은 숨긴 것이 아니다', async () => {
    const { snapshot } = await open({})
    expect(isCoreHidden({ ...snapshot, sections: { core: { ok: false, error: HIDDEN.error, data: null } } })).toBe(false)
  })

  it('운영 DB 에서 바로 센 코어로 core 만 바꾼다. 숨긴 코어도 덮는다', async () => {
    for (const source of ['live', 'admin-api']) {
      vi.resetModules()
      const { snapshot, snapshotStale, asked } = await open({ api: () => Response.json({ ...live, source }), team: ['aaaaaaaa'] })
      expect(snapshotStale).toBeNull()
      expect(snapshot.sections.core).toEqual({ ok: true, error: null, data: { ...live, source } })
      expect(snapshot.sections.app).toEqual(app)
      expect(asked).toContain('https://acttub.com/v2/admin/ops-core?exclude_actors=aaaaaaaa')
    }
  })

  it('ACTTUB_API_BASE 가 있으면 그 주소의 API 를 부르고, 토큰이 없으면 부르지 않는다', async () => {
    vi.stubEnv('ACTTUB_API_BASE', 'http://api:8080/')
    expect((await open({ api: () => Response.json(live) })).asked).toContain('http://api:8080/v2/admin/ops-core')
    const { asked, snapshot } = await open({})
    expect(asked).toHaveLength(0) // 저장본은 방금 읽은 것을 쓴다
    expect(snapshot.sections.core.data).toEqual(backup)
  })

  it('바로 세지 못하면 백업 값에 까닭만 붙이고, 숨긴 코어는 숨긴 채로 둔다', async () => {
    const api = () => new Response('x', { status: 503 })
    expect(await coreOf({ api })).toEqual({ ok: true, error: null, data: { ...backup, live_error: '운영 숫자 요청을 서버가 처리하지 못했어요. (HTTP 503)' } })
    expect(await coreOf({ api: () => Response.json({}) })).toMatchObject({ data: { source: 'backup', live_error: '운영 숫자 응답에 지표가 없습니다.' } })
    const long = await coreOf({ api: () => Response.json({ detail: [{ msg: '가'.repeat(500) }] }, { status: 422 }) })
    expect(long.data!.live_error).toHaveLength(160)
    for (const failed of [api, undefined]) {
      vi.resetModules()
      expect(await coreOf({ api: failed, team: ['aaaaaaaa'] })).toEqual(HIDDEN)
    }
  })

  it('운영 API 에 아직 그 경로가 없으면(404) 백업 값을 그대로 쓴다', async () => {
    expect(await coreOf({ api: () => new Response(null, { status: 404 }) })).toEqual({ ok: true, error: null, data: backup })
  })

  it('스냅샷을 기다리지 않고 코어도 함께 읽기 시작한다', async () => {
    const { askedAtOnce, snapshot } = await open({ api: () => Response.json(live) })
    expect(askedAtOnce.map((url) => new URL(url).host).sort()).toEqual(['acttub.com', 'api.github.com'])
    expect(snapshot.sections.core.data).toEqual(live)
  })

  it('코어가 스냅샷보다 먼저 실패해도 화면은 스냅샷으로 뜬다', async () => {
    const gitHub = async () => { await new Promise((resolve) => setTimeout(resolve, 5)); return stored() }
    const { snapshot, snapshotStale } = await open({ gitHub, api: () => { throw new Error('끊김') } })
    expect(snapshotStale).toBeNull()
    expect(snapshot.generated_at).toBe('2026-09-26T16:00:00+09:00')
  })

  it('저장본을 못 읽으면 빈 자리표시자에 까닭을 붙이고, 빠진 구역은 미연결로 채운다', async () => {
    const failing = [
      [() => { throw new DOMException('The operation was aborted due to timeout', 'TimeoutError') }, 'GitHub가 10초 안에 답하지 않음'],
      [() => new Response('x', { status: 503 }), 'GitHub 읽기 실패 (503): src/data/ops-snapshot.json.gz'],
      [() => new Response(gzipSync('{}')), '저장소 파일 형식이 예상과 다름'],
    ] as const
    for (const [gitHub, why] of failing) {
      vi.resetModules()
      const { snapshot, snapshotStale } = await open({ gitHub, core: false })
      expect(snapshotStale).toBe(why)
      expect(Object.keys(snapshot.sections)).toEqual(expect.arrayContaining(EXPECTED_SECTIONS))
      expect(snapshot.sections.seo.ok).toBe(false)
    }
  })

  it('코어를 안 쓰는 화면이면 코어를 부르지 않는다', async () => {
    const { asked } = await open({ core: false, api: () => Response.json(live) })
    expect(asked.map((url) => new URL(url).host)).toEqual(['api.github.com'])
  })
})

it('공개 주소마다 응답을 보고, 동의 문서는 앱처럼 불러 버전을 읽는다', async () => {
  const api = vi.fn(async (url: string, _init: RequestInit) => {
    if (url.includes('/v2/')) return Response.json({ documents: [{ type: 'privacy', version: '1.2' }] })
    if (url.includes('voice')) throw new TypeError('fetch failed')
    return new Response(null, { status: url.includes('mono') ? 503 : 200 })
  })
  vi.stubGlobal('fetch', api)
  const { domains, consents } = await runLiveProbes()
  expect(domains.filter(({ status }) => status !== 200)).toMatchObject([
    { label: '보이스 컬러', status: null, error: 'fetch failed' }, { label: '나만의 독백', status: 503, error: null },
  ])
  expect(consents).toEqual({ error: false, documents: [{ type: 'privacy', version: '1.2' }] })
  expect(api.mock.calls.find(([url]) => url.includes('/v2/'))![1].headers).toMatchObject({ 'X-Acttub-Client': 'ops/1' })
  for (const [, { signal }] of api.mock.calls) expect(signal).toBeInstanceOf(AbortSignal)
  for (const answer of [() => Response.json({}, { status: 426 }), () => new Response('점검 중')]) {
    api.mockImplementation(async () => answer())
    expect((await runLiveProbes()).consents).toEqual({ error: true, documents: [] })
  }
})

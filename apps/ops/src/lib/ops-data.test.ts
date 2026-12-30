import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { buildAlarms, CORE_TEAM_ACTOR_EXCLUSION_ERROR, CORE_TEAM_ACTOR_EXCLUSION_ERROR_CODE, CORE_TEAM_ACTOR_EXCLUSION_UI_MESSAGE, coreSourceLabel, EXPECTED_SECTIONS, guardCoreTeamActorExclusion, isCoreTeamActorExclusionGuardError, readSnapshot, teamActors, withLiveCore, type Snapshot } from './ops-data'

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
    collector_version: 'test',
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
    expect(buildAlarms(healthy(), null, { domains: [domain(200), domain(503), domain(null)], consents: { status: 500, error: 'HTTP 500', documents: [] } }))
      .toEqual(['응답 이상 2곳', '동의 문서 조회 실패'])
  })
})

describe('withLiveCore', () => {
  const base = (): Snapshot => ({
    generated_at: '2026-09-26T00:18:30+09:00',
    collector_version: 'test',
    sections: {
      core: { ok: true, error: null, data: { source: 'backup', as_of: '2026-09-25T04:00+09:00', metrics: [{ label: '가입자' }] } },
      app: { ok: true, error: null, data: { x: 1 } },
    },
  })

  it('운영 DB 에서 바로 센 코어로 core 만 바꾼다', async () => {
    const live = { source: 'live', as_of: '2026-09-26T01:50+09:00', metrics: [{ label: '가입자' }] }
    const next = await withLiveCore(base(), async () => live)
    expect(next.sections.core).toEqual({ ok: true, error: null, data: live })
    expect(next.sections.app).toEqual(base().sections.app)
  })

  it('토큰이 없어 null 이면 백업 값을 그대로 둔다', async () => {
    expect(await withLiveCore(base(), async () => null)).toEqual(base())
  })

  it('실패하면 백업 값에 사유만 붙인다', async () => {
    const next = await withLiveCore(base(), async () => { throw new Error('운영 API ops-core HTTP 404') })
    expect(next.sections.core.data?.source).toBe('backup')
    expect(next.sections.core.data?.live_error).toBe('운영 API ops-core HTTP 404')
  })

  it('guard 로 막힌 core 도 direct live/admin-api 성공 응답이면 정상 core 로 회복한다', async () => {
    const blocked: Snapshot = {
      generated_at: '2026-09-26T00:18:30+09:00',
      collector_version: 'test',
      sections: {
        core: { ok: false, error: CORE_TEAM_ACTOR_EXCLUSION_ERROR, error_code: CORE_TEAM_ACTOR_EXCLUSION_ERROR_CODE, data: null },
      },
    }
    const live = { source: 'live', metrics: [{ label: '가입자' }] }
    const adminApi = { source: 'admin-api', metrics: [{ label: '가입자' }] }

    expect((await withLiveCore(blocked, async () => live)).sections.core).toEqual({ ok: true, error: null, data: live })
    expect((await withLiveCore(blocked, async () => adminApi)).sections.core).toEqual({ ok: true, error: null, data: adminApi })
  })
})

describe('guardCoreTeamActorExclusion', () => {
  afterEach(() => vi.unstubAllEnvs())
  const guardError = CORE_TEAM_ACTOR_EXCLUSION_ERROR
  const snap = (data: Record<string, any>): Snapshot => ({
    generated_at: '2026-09-26T16:00:00+09:00',
    collector_version: 'test',
    sections: {
      core: { ok: true, error: null, data: { source: 'backup', ...data } },
    },
  })

  const expectBlocked = (snapshot: Snapshot) => {
    expect(snapshot.sections.core).toEqual({ ok: false, error: guardError, error_code: CORE_TEAM_ACTOR_EXCLUSION_ERROR_CODE, data: null })
  }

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

  it('2배우 중 1명이 팀인 옛 백업은 가입/퍼널을 부분 보정하지 않고 core 전체를 막는다', () => {
    const old = snap({
      metrics: [{ label: '가입자', total_real: 2 }],
      funnels: { all: [{ step: '가입', users_real: 2 }] },
      sessions: [
        { actor: '배우 aaaaaaaa', is_team: true },
        { actor: '배우 bbbbbbbb', is_team: false },
      ],
    })

    expectBlocked(guardCoreTeamActorExclusion(old, ['aaaaaaaa']))
  })

  it('metadata 의 excluded_actors 가 현재 목록과 같으면 이미 일관된 집계를 그대로 쓴다', () => {
    const coherent = snap({
      excluded_actors: ['aaaaaaaa'],
      metrics: [{ label: '가입자', total_real: 1 }],
      funnels: { all: [{ step: '가입', users_real: 1 }] },
    })

    expect(guardCoreTeamActorExclusion(coherent, ['aaaaaaaa']).sections.core).toEqual(coherent.sections.core)
  })

  it('현재 목록에 배우가 추가되었는데 백업 metadata 에 없으면 막는다', () => {
    expectBlocked(guardCoreTeamActorExclusion(snap({ excluded_actors: ['aaaaaaaa'] }), ['aaaaaaaa', 'bbbbbbbb']))
  })

  it('현재 목록에서 배우가 삭제되었는데 백업 metadata 에 남아 있으면 막는다', () => {
    expectBlocked(guardCoreTeamActorExclusion(snap({ excluded_actors: ['aaaaaaaa', 'bbbbbbbb'] }), ['aaaaaaaa']))
  })

  it('대소문자와 중복은 canonical set 으로 비교한다', () => {
    const coherent = snap({ excluded_actors: ['AAAAAAAA', 'aaaaaaaa'] })

    expect(guardCoreTeamActorExclusion(coherent, ['aaaaaaaa', 'AAAAAAAA']).sections.core).toEqual(coherent.sections.core)
  })

  it('명시된 metadata 가 malformed 이면 현재 목록이 비어도 막는다', () => {
    expectBlocked(guardCoreTeamActorExclusion(snap({ excluded_actors: ['not-an-actor'] }), []))
    expectBlocked(guardCoreTeamActorExclusion(snap({ excluded_actors: 'aaaaaaaa' }), []))
  })

  it('현재 팀 배우 목록이 비어 있으면 metadata 없는 legacy 백업을 허용한다', () => {
    const legacy = snap({ metrics: [{ label: '가입자', total_real: 2 }] })

    expect(guardCoreTeamActorExclusion(legacy, []).sections.core).toEqual(legacy.sections.core)
  })

  it('persisted live 도 metadata 가 없거나 맞지 않으면 막고, 맞으면 통과시킨다', () => {
    expectBlocked(guardCoreTeamActorExclusion(snap({ source: 'live' }), ['aaaaaaaa']))
    expectBlocked(guardCoreTeamActorExclusion(snap({ source: 'live', excluded_actors: ['bbbbbbbb'] }), ['aaaaaaaa']))

    const coherent = snap({ source: 'live', excluded_actors: ['aaaaaaaa'], metrics: [{ label: '가입자' }] })
    expect(guardCoreTeamActorExclusion(coherent, ['aaaaaaaa']).sections.core).toEqual(coherent.sections.core)
  })

  it('persisted admin-api/rds 도 metadata 가 없으면 막는다', () => {
    expectBlocked(guardCoreTeamActorExclusion(snap({ source: 'admin-api' }), ['aaaaaaaa']))
    expectBlocked(guardCoreTeamActorExclusion(snap({ source: 'rds' }), ['aaaaaaaa']))
  })

  it('OpsPage UI gate 는 문자열 비교 대신 전용 error_code 만 본다', () => {
    const blocked = guardCoreTeamActorExclusion(snap({}), ['aaaaaaaa']).sections.core

    expect(isCoreTeamActorExclusionGuardError(blocked)).toBe(true)
    expect(isCoreTeamActorExclusionGuardError({ ok: false, error: CORE_TEAM_ACTOR_EXCLUSION_ERROR, data: null })).toBe(false)
    expect(CORE_TEAM_ACTOR_EXCLUSION_UI_MESSAGE).toBe('팀 제외 목록이 백업 집계에 반영되지 않아 지표를 잠시 숨겼습니다. 운영 데이터가 복구되거나 새 백업이 수집되면 다시 표시됩니다.')
  })
})

describe('readSnapshot core team actor guard', () => {
  const guardError = CORE_TEAM_ACTOR_EXCLUSION_ERROR
  beforeEach(() => vi.stubEnv('OPS_TEAM_ACTORS', JSON.stringify({ actors: [{ actor: 'aaaaaaaa', who: '테스트' }] })))
  afterEach(() => vi.unstubAllEnvs())
  const staleBackup = (): Snapshot => ({
    generated_at: '2026-09-26T16:00:00+09:00',
    collector_version: 'test',
    sections: {
      core: { ok: true, error: null, data: { source: 'backup', metrics: [{ label: '가입자', total_real: 2 }] } },
    },
  })

  it('live core 를 읽으면 guard 로 막힌 백업 core 를 정상 core 로 덮는다', async () => {
    const live = { source: 'live', metrics: [{ label: '가입자', total_real: 1 }] }
    const { snapshot, snapshotStale } = await readSnapshot(true, {
      readBranchSnapshot: async () => staleBackup(),
      readLiveCore: async () => live,
    })

    expect(snapshotStale).toBeNull()
    expect(snapshot.sections.core).toEqual({ ok: true, error: null, data: live })
  })

  it('admin-api core 를 직접 읽어도 guard 로 막힌 persisted core 를 정상 core 로 덮는다', async () => {
    const adminApi = { source: 'admin-api', metrics: [{ label: '가입자', total_real: 1 }] }
    const { snapshot } = await readSnapshot(true, {
      readBranchSnapshot: async () => staleBackup(),
      readLiveCore: async () => adminApi,
    })

    expect(snapshot.sections.core).toEqual({ ok: true, error: null, data: adminApi })
  })

  it('live core 가 throw 하면 guard 오류가 없어지지 않는다', async () => {
    const { snapshot } = await readSnapshot(true, {
      readBranchSnapshot: async () => staleBackup(),
      readLiveCore: async () => { throw new Error('운영 API 실패') },
    })

    expect(snapshot.sections.core).toEqual({ ok: false, error: guardError, error_code: CORE_TEAM_ACTOR_EXCLUSION_ERROR_CODE, data: null })
  })

  it('live core 가 null 이면 guard 오류가 유지된다', async () => {
    const { snapshot } = await readSnapshot(true, {
      readBranchSnapshot: async () => staleBackup(),
      readLiveCore: async () => null,
    })

    expect(snapshot.sections.core).toEqual({ ok: false, error: guardError, error_code: CORE_TEAM_ACTOR_EXCLUSION_ERROR_CODE, data: null })
  })
})

describe('readSnapshot 읽는 순서', () => {
  beforeEach(() => vi.stubEnv('OPS_TEAM_ACTORS', JSON.stringify({ actors: [] })))
  afterEach(() => vi.unstubAllEnvs())
  const stored = (): Snapshot => ({ generated_at: '2026-09-26T16:00:00+09:00', collector_version: 'test', sections: {} })

  it('스냅샷을 기다리지 않고 코어도 함께 읽기 시작한다', async () => {
    const started: string[] = []
    let release = () => {}
    const gate = new Promise<void>((resolve) => { release = resolve })
    const reading = readSnapshot(true, {
      readBranchSnapshot: async () => { started.push('snapshot'); await gate; return stored() },
      readLiveCore: async () => { started.push('core'); await gate; return { source: 'live', metrics: [] } },
    })
    expect(started.sort()).toEqual(['core', 'snapshot'])
    release()
    expect((await reading).snapshot.sections.core.data).toEqual({ source: 'live', metrics: [] })
  })

  it('코어가 스냅샷보다 먼저 실패해도 화면은 스냅샷으로 뜬다', async () => {
    const { snapshot, snapshotStale } = await readSnapshot(true, {
      readBranchSnapshot: async () => { await new Promise((resolve) => setTimeout(resolve, 5)); return stored() },
      readLiveCore: async () => { throw new Error('운영 API 실패') },
    })
    expect(snapshotStale).toBeNull()
    expect(snapshot.generated_at).toBe(stored().generated_at)
  })

  it('GitHub 시간 초과는 사람이 읽을 사유로 알린다', async () => {
    const { snapshotStale } = await readSnapshot(true, {
      core: false,
      readBranchSnapshot: async () => { throw new DOMException('The operation was aborted due to timeout', 'TimeoutError') },
    })
    expect(snapshotStale).toBe('GitHub가 10초 안에 답하지 않음')
  })

  it('로그인 전이거나 코어를 안 쓰는 화면이면 코어를 부르지 않는다', async () => {
    const readLiveCore = vi.fn(async () => ({ metrics: [] }))
    await readSnapshot(false, { readLiveCore })
    await readSnapshot(true, { core: false, readBranchSnapshot: async () => stored(), readLiveCore })
    expect(readLiveCore).not.toHaveBeenCalled()
  })
})

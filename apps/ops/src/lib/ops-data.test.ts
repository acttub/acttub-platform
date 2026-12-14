import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { CORE_TEAM_ACTOR_EXCLUSION_ERROR, CORE_TEAM_ACTOR_EXCLUSION_ERROR_CODE, CORE_TEAM_ACTOR_EXCLUSION_UI_MESSAGE, coreSourceLabel, derive, guardCoreTeamActorExclusion, isCoreTeamActorExclusionGuardError, parseSprintGoal, readSnapshot, serverAlarms, teamActors, withLiveCore, type Snapshot } from './ops-data'

describe('parseSprintGoal', () => {
  it('코어 목표 숫자를 변환하되 null은 유지한다', () => {
    const sprintGoal = parseSprintGoal({
      ok: true,
      error: null,
      data: {
        sprint_goal: {
          sprint: 'S13',
          start: '2026-09-07',
          end: '2026-09-20',
          targets: { dau: '10', wau: '100', coach_sessions: '150' },
          basis_date: '2026-09-08',
          dau: null,
          wau: '12',
          coach_sessions: '40',
          daily: [
            { date: '2026-09-07', dau: '1', wau: '5', coach_sessions_cum: '12' },
          ],
        },
      },
    })

    expect(sprintGoal).toMatchObject({
      targets: { dau: 10, wau: 100, coach_sessions: 150 },
      dau: null,
      wau: 12,
      coach_sessions: 40,
      daily: [{ dau: 1, wau: 5, coach_sessions_cum: 12 }],
    })
  })

  it('목표가 없거나 코어 수집이 실패하면 null이다', () => {
    expect(parseSprintGoal({ ok: true, error: null, data: {} })).toBeNull()
    expect(parseSprintGoal({ ok: false, error: '실패', data: { sprint_goal: {} } })).toBeNull()
  })
})

describe('serverAlarms', () => {
  it('연결 오류를 그대로 반환한다', () => {
    expect(serverAlarms({ error: '연결 시간 초과', ok: false, http_status: null })).toEqual([
      '연결 시간 초과',
    ])
  })

  it('정상 응답에는 알람이 없다', () => {
    expect(serverAlarms({ error: null, ok: true, http_status: 200 })).toEqual([])
  })

  it('비정상 HTTP 상태를 코드와 함께 반환한다', () => {
    expect(serverAlarms({ error: null, ok: false, http_status: 503 })).toEqual(['HTTP 503'])
  })

  it('상태 코드 없는 비정상 응답을 설명한다', () => {
    expect(serverAlarms({ error: null, ok: false, http_status: null })).toEqual(['응답 이상'])
  })
})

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

describe('derive overview', () => {
  const day = (n: number) => `2026-08-${String(n).padStart(2, '0')}`
  const snapshot = {
    generated_at: '2026-08-15T03:00:00Z',
    collector_version: 'test',
    sections: {
      core: {
        ok: true,
        error: null,
        data: {
          daily_active: Array.from({ length: 14 }, (_, index) => {
            const value = index + 1
            return {
              date: day(value),
              signups_real: value,
              signups_app_real: 1,
              active_real: value * 2,
              active_app_real: value,
              coach_real: 1,
              returning_real: value - 1,
            }
          }),
          funnels: {},
          funnels_by_platform: {
            all: {
              앱: [{ step: '가입', users_real: 20 }],
              웹: [{ step: '가입', users_real: 40 }],
            },
            d7: {
              앱: [{ step: '코치 대화', users_real: 3 }],
              웹: [{ step: '코치 대화', users_real: 5 }],
            },
            h24: {
              앱: [{ step: '가입', users_real: 3 }, { step: '코치 대화', users_real: 1 }],
              웹: [{ step: '가입', users_real: 4 }, { step: '코치 대화', users_real: 2 }],
            },
          },
          metrics: [
            { label: '가입자', h24_real: 7, total_real: 300 },
            { label: '코치 대화', h24_real: 5, d7_real: 11, total_real: 90 },
          ],
          gap_stated: { h24: 1, d7: 2, all: 7 },
          // 덤프 시각 2026-08-14T19:00Z. 24시간 창은 (08-13 19:00Z, 08-14 19:00Z].
          as_of: '2026-08-15T04:00+09:00',
          sessions: [
            { actor: 'A', platform: '앱', is_team: false, created_at: '2026-08-14T10:00:00+00:00' },
            { actor: 'A', platform: '앱', is_team: false, created_at: '2026-08-14T12:00:00+00:00' },
            { actor: 'B', platform: '웹', is_team: false, created_at: '2026-08-14T18:00:00+00:00' },
            { actor: 'D', platform: '웹', is_team: false, created_at: '2026-08-13T20:00:00+00:00' },
            { actor: 'T', platform: '웹', is_team: true, created_at: '2026-08-14T15:00:00+00:00' },
            { actor: 'C', platform: '앱', is_team: false, created_at: '2026-08-13T10:00:00+00:00' },
          ],
        },
      },
      app: {
        ok: true,
        error: null,
        data: {
          installs: { first_open_7d: 40, app_remove_7d: 9 },
          events: [
            { event: 'first_open', today: 6, d7: 40 },
            { event: 'app_remove', today: 1, d7: 9 },
          ],
        },
      },
      edge: {
        ok: true,
        error: null,
        data: {
          days: Array.from({ length: 14 }, (_, index) => ({
            date: day(index + 1),
            devices: index < 7 ? 10 : 20,
            visits: index + 3,
            page_views: index + 5,
          })),
          h24: { devices: 42, prev_devices: 21 },
        },
      },
    },
  } as any

  it('핵심 지표를 최근 24시간으로 계산한다 — 코어는 덤프 시각 기준, 활성은 세션 목록에서 사람 수', () => {
    const { overview } = derive(snapshot)
    const kpi = (label: string) => overview.kpis.find((item) => item.label === label)!

    expect(kpi('가입').all).toMatchObject({ value: 7, prev: null })
    expect(kpi('가입').app.value).toBe(3)
    expect(kpi('가입').web.value).toBe(4)
    expect(kpi('가입').all.sub).toContain('24시간(8/15 04:00 기준)')
    // A(앱 2회)·B(웹)·D(웹, 창 시작 1시간 뒤) = 3명. 팀 T 는 빼고, C 는 직전 24시간.
    expect(kpi('활성 사용자').all).toMatchObject({ value: 3, prev: 1 })
    expect(kpi('활성 사용자').app).toMatchObject({ value: 1, prev: 1 })
    expect(kpi('활성 사용자').web).toMatchObject({ value: 2, prev: 0 })
    expect(kpi('코칭 대화').all.value).toBe(5)
    expect(kpi('코칭 대화').app.value).toBe(1)
    expect(kpi('코칭 대화').web.value).toBe(2)
    expect(kpi('자기 문장').all.value).toBe(1)
    expect(kpi('웹 방문 기기').all).toMatchObject({ value: 42, prev: 21 })
    expect(kpi('웹 방문 기기').all.sub).toMatch(/^24시간 · 어제 20 · Cloudflare$/)
    expect(kpi('앱 설치').all).toMatchObject({ value: 6, prev: null })
    expect(kpi('앱 설치').all.sub).toContain('오늘 0시부터 첫 실행 · 7일 40 · 삭제 1')
  })

  it('수집기가 24시간 창을 아직 안 주면 웹 방문 기기는 오늘(UTC)로 떨어진다', () => {
    const edge = snapshot.sections.edge
    const { overview } = derive({
      ...snapshot,
      sections: { ...snapshot.sections, edge: { ...edge, data: { ...edge.data, h24: undefined, today: { date: '2026-08-15', devices: 9 } } } },
    })
    const devices = overview.kpis.find((item) => item.label === '웹 방문 기기')!
    expect(devices.all).toMatchObject({ value: 9, prev: null })
    expect(devices.all.sub).toBe('오늘 0시(UTC)부터 · 어제 20 · Cloudflare')
  })

  it('웹 세션 이용은 팀 제외 전체에서 앱을 뺀 값이고, 앱 값이 없는 옛 행은 null이다', () => {
    const { dailyActive } = derive(snapshot)
    // 시험 행은 active_real = 2n, active_app_real = n 이라 웹은 n 이다.
    expect(dailyActive[0]).toMatchObject({ active_real: 2, active_app_real: 1, active_web_real: 1 })
    expect(dailyActive[13]).toMatchObject({ active_real: 28, active_app_real: 14, active_web_real: 14 })
    const legacy = derive({
      ...snapshot,
      sections: {
        ...snapshot.sections,
        core: { ok: true, error: null, data: { daily_active: [{ date: day(1), active_real: 3 }] } },
      },
    })
    expect(legacy.dailyActive[0].active_app_real).toBeNull()
    expect(legacy.dailyActive[0].active_web_real).toBeNull()
    expect(dailyActive[0].coach_real).toBe(1)
    expect(legacy.dailyActive[0].coach_real).toBeNull()
  })

  it('hero의 모든 계열을 같은 날짜 길이로 맞춘다', () => {
    const { hero } = derive(snapshot).overview
    expect(hero.dates).toHaveLength(14)
    expect(hero.series).toHaveLength(9)
    expect(hero.series.map((series) => series.key)).toEqual(
      expect.arrayContaining(['use_app', 'use_web', 'act_app', 'act_web']),
    )
    expect(hero.series.every((series) => series.values.length === hero.dates.length)).toBe(true)
  })

  it('sections가 비어 있어도 overview를 안전하게 만든다', () => {
    const empty = derive({ generated_at: '', collector_version: '', sections: {} })
    expect(empty.overview.kpis).toHaveLength(6)
    expect(empty.overview.hero.dates).toEqual([])
    expect(empty.overview.edgeDaily).toEqual([])
    expect(empty.overview.funnels.app.all).toEqual([])
    expect(empty.overview.goals).toBeNull()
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


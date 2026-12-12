import { describe, expect, it } from 'vitest'
import { deriveUnifiedOverview, type ActivityRow } from './unified-overview'

const AS_OF = '2026-09-24T04:00:00+09:00'

function activity(overrides: Partial<ActivityRow> = {}): ActivityRow {
  const feature = overrides.feature ?? 'coaching'
  return {
    activity_id: overrides.activity_id ?? `${feature}:${Math.random().toString(36).slice(2)}`,
    feature,
    created_at: overrides.created_at ?? '2026-09-23T03:00:00Z',
    actor: overrides.actor ?? '배우 a',
    signup_at: overrides.signup_at ?? '2026-09-20T00:00:00Z',
    platform: overrides.platform ?? '앱',
    device: overrides.device ?? '안드로이드 앱',
    status: overrides.status ?? 'completed',
    is_team: false,
    ...(overrides.signup_d7 !== undefined ? { signup_d7: overrides.signup_d7 } : {}),
  }
}

function signupRows(users: number) {
  return [{ step: '가입', users, users_real: users }]
}

function snapshot({
  rows,
  sessions = [],
  asOf = AS_OF,
  coreOk = true,
  includeRows = true,
  dailyActive = [],
  jira = false,
  extraCore = {},
  funnelCounts = { all: 16, d7: 6, allApp: 10, d7App: 4, allWeb: 6, d7Web: 2 },
}: {
  rows?: unknown[]
  sessions?: any[]
  asOf?: string
  coreOk?: boolean
  includeRows?: boolean
  dailyActive?: any[]
  jira?: boolean
  extraCore?: Record<string, any>
  funnelCounts?: { all: number; d7: number; allApp: number; d7App: number; allWeb: number; d7Web: number }
} = {}) {
  const core: Record<string, any> = {
    as_of: asOf,
    source: 'live',
    sessions,
    daily_active: dailyActive,
    funnels: { all: signupRows(funnelCounts.all), d7: signupRows(funnelCounts.d7) },
    funnels_by_platform: {
      all: { 앱: signupRows(funnelCounts.allApp), 웹: signupRows(funnelCounts.allWeb) },
      d7: { 앱: signupRows(funnelCounts.d7App), 웹: signupRows(funnelCounts.d7Web) },
    },
    ...extraCore,
  }
  if (includeRows) core.activity_rows = rows ?? []
  return {
    generated_at: '2026-09-24T04:05:00+09:00',
    sections: {
      core: { ok: coreOk, data: core },
      ...(jira ? {
        jira: {
          ok: true,
          data: {
            board_url: 'https://jira.example/board',
            active_sprints: [{
              name: 'S14',
              goal: 'DAU: 10 / WAU: 100 / 총 세션수: 20',
              start_date: '2026-09-18T00:00:00Z',
              end_date: '2026-09-30T00:00:00Z',
              total: 3,
              done: 1,
              incomplete: 2,
              board: [],
            }],
          },
        },
      } : {}),
    },
  }
}

describe('deriveUnifiedOverview availability', () => {
  it('activity_rows가 없으면 코칭 sessions로 대체하지 않고 통합 지표를 unknown으로 둔다', () => {
    const result = deriveUnifiedOverview(snapshot({
      includeRows: false,
      sessions: [{ practice_session_id: 'legacy', created_at: '2026-09-23T00:00:00Z', actor: 'legacy', is_team: false }],
    }), 'day')

    expect(result.available).toBe(false)
    expect(result.reason).toContain('activity_rows')
    expect(result).toMatchObject({
      trend: null,
      sprint: null,
      burnup: null,
      cohorts: null,
      nextWeek: null,
      actors: [],
      funnels: { allApp: [], d7App: [], allWeb: [], d7Web: [], all: [], d7: [] },
      headline: null,
    })
  })

  it('실제 빈 배열은 available이며 0과 unknown을 구분한다', () => {
    const result = deriveUnifiedOverview(snapshot({ rows: [] }), 'day')

    expect(result.available).toBe(true)
    expect(result.reason).toBeNull()
    expect(result.trend?.current).toMatchObject({ from: '2026-09-23', practiced: 0, repeat: 0, sessions: 0 })
    expect(result.actors).toEqual([])
    expect(result.funnels.all.map((step) => step.users)).toEqual([16, 0, 0, 0])
    expect(result.cohorts).not.toBeNull()
  })

  it('팀·미래·중복이 아닌 malformed 행이 하나라도 있으면 전체 통합 지표를 unknown으로 둔다', () => {
    const result = deriveUnifiedOverview(snapshot({ rows: [
      activity({ activity_id: 'reading:ok', feature: 'reading' }),
      { activity_id: 'challenge:bad', feature: 'challenge', created_at: 'not-a-date' },
    ] }), 'day')

    expect(result.available).toBe(false)
    expect(result.reason).toBe('activity_rows[1] 형식이 잘못됐다')
    expect(result).toMatchObject({ trend: null, sprint: null, burnup: null, cohorts: null, nextWeek: null, actors: [], headline: null })
    expect(result.funnels.all).toEqual([])
  })
})

describe('통합 이력 정규화와 사용자 목록', () => {
  it('세 기능의 같은 actor를 합치고 ID 중복·팀·미래 행을 정상적으로 제외한다', () => {
    const original = {
      practice_session_id: 'c1',
      created_at: '2026-09-18T01:00:00Z',
      actor: '배우 same',
      nth: 99,
      total: 99,
      is_team: false,
      platform: '앱',
      device: '옛 기기',
      signup_at: '2026-09-20T00:00:00Z',
      status: 'analyzed',
      coach_session_id: 'coach-1',
      coach_status: 'closed',
      close_reason: 'exhausted',
      turns_actor: 4,
    }
    const duplicate = activity({
      activity_id: 'reading:r1', feature: 'reading', actor: '배우 same',
      created_at: '2026-09-22T01:00:00Z', status: 'completed',
    })
    const rawRows: unknown[] = [
      activity({ activity_id: 'coaching:c1', actor: '배우 same', created_at: '2026-09-18T01:00:00Z', status: 'analyzed' }),
      duplicate,
      { ...duplicate },
      activity({ activity_id: 'challenge:h1', feature: 'challenge', actor: '배우 same', created_at: '2026-09-23T04:00:00Z', status: 'visible' }),
      activity({ activity_id: 'reading:r2', feature: 'reading', actor: '배우 reading', created_at: '2026-09-23T02:00:00Z', status: 'completed', platform: '웹', device: '맥' }),
      activity({ activity_id: 'coaching:c2', actor: '배우 coach', created_at: '2026-09-23T03:00:00Z', status: 'analyzed' }),
      { ...activity({ activity_id: 'challenge:team', feature: 'challenge', actor: '팀' }), is_team: true },
      activity({ activity_id: 'reading:future', feature: 'reading', actor: '미래', created_at: '2026-09-23T19:00:00.001Z' }),
    ]
    const result = deriveUnifiedOverview(snapshot({
      rows: rawRows,
      sessions: [
        original,
        { ...original, practice_session_id: 'c2', actor: '배우 coach', created_at: '2026-09-23T03:00:00Z', coach_session_id: 'coach-2', turns_actor: 6 },
      ],
    }), 'day')

    expect(result.trend?.current).toMatchObject({ practiced: 3, sessions: 3 })
    expect(result.actors.map((actor) => actor.actor)).toEqual(['배우 same', '배우 coach', '배우 reading'])

    const same = result.actors.find((actor) => actor.actor === '배우 same')!
    expect(same).toMatchObject({ sessions: 3, lifetime: 3, featureCounts: { coaching: 1, reading: 1, challenge: 1 } })
    expect(same.last).toMatchObject({
      practiceSessionId: 'challenge:h1',
      feature: 'challenge',
      featureLabel: '챌린지',
      href: '/ops/challenges',
      status: '공개',
      coach: 'good',
    })

    const coach = result.actors.find((actor) => actor.actor === '배우 coach')!
    expect(coach.last).toMatchObject({
      practiceSessionId: 'coaching:c2',
      coachSessionId: 'coach-2',
      turns: 6,
      status: '코치가 마무리',
      feature: 'coaching',
      featureLabel: '코칭',
      href: '/ops/sessions?session=coach-2',
    })

    const reading = result.actors.find((actor) => actor.actor === '배우 reading')!
    expect(reading.last).toMatchObject({ status: '완료', feature: 'reading', href: '/ops/reading' })
    expect(rawRows).toHaveLength(8)
    expect(original).toMatchObject({ nth: 99, total: 99, practice_session_id: 'c1' })
  })

  it('coachSessionId가 없으면 coaching: 접두어를 뺀 원본 practice id로 Langfuse에 연결한다', () => {
    const result = deriveUnifiedOverview(snapshot({ rows: [
      activity({ activity_id: 'coaching:practice-raw-1', actor: '배우 raw', status: 'analyzed' }),
    ] }), 'day')

    expect(result.actors[0].last).toMatchObject({
      practiceSessionId: 'coaching:practice-raw-1',
      coachSessionId: null,
      href: '/ops/langfuse/practice-raw-1',
    })
  })

  it('featureCounts는 actor.sessions와 같은 최근 7일만 세고 lifetime은 전체 통합 이력을 유지한다', () => {
    const result = deriveUnifiedOverview(snapshot({ rows: [
      activity({ activity_id: 'coaching:old', actor: '배우 mixed', created_at: '2026-08-01T01:00:00Z', signup_at: '2026-08-01T00:00:00Z' }),
      activity({ activity_id: 'reading:recent', feature: 'reading', actor: '배우 mixed', created_at: '2026-09-22T01:00:00Z' }),
      activity({ activity_id: 'challenge:recent', feature: 'challenge', actor: '배우 mixed', created_at: '2026-09-23T01:00:00Z', status: 'visible' }),
    ] }), 'day')

    expect(result.actors[0]).toMatchObject({
      sessions: 2,
      lifetime: 3,
      featureCounts: { coaching: 0, reading: 1, challenge: 1 },
    })
  })

  it('리딩과 챌린지 SQL status를 표시용 한국어와 상태 레벨로 바꾼다', () => {
    const rows = [
      activity({ activity_id: 'reading:completed', feature: 'reading', actor: 'reading-completed', status: 'completed' }),
      activity({ activity_id: 'reading:stopped', feature: 'reading', actor: 'reading-stopped', status: 'stopped' }),
      activity({ activity_id: 'reading:progress', feature: 'reading', actor: 'reading-progress', status: 'in_progress' }),
      activity({ activity_id: 'challenge:visible', feature: 'challenge', actor: 'challenge-visible', status: 'visible' }),
      activity({ activity_id: 'challenge:hidden', feature: 'challenge', actor: 'challenge-hidden', status: 'hidden' }),
      activity({ activity_id: 'challenge:deleted', feature: 'challenge', actor: 'challenge-deleted', status: 'deleted' }),
    ]
    const result = deriveUnifiedOverview(snapshot({ rows }), 'day')
    const last = Object.fromEntries(result.actors.map((actor) => [actor.actor, actor.last]))

    expect(last['reading-completed']).toMatchObject({ status: '완료', coach: 'good' })
    expect(last['reading-stopped']).toMatchObject({ status: '중단', coach: 'warn' })
    expect(last['reading-progress']).toMatchObject({ status: '진행 중', coach: 'warn' })
    expect(last['challenge-visible']).toMatchObject({ status: '공개', coach: 'good' })
    expect(last['challenge-hidden']).toMatchObject({ status: '숨김', coach: 'warn' })
    expect(last['challenge-deleted']).toMatchObject({ status: '삭제됨', coach: 'info' })
  })

  it('전체 통합 순서의 nth/total이 lifetime과 코호트 repeat에 반영된다', () => {
    const result = deriveUnifiedOverview(snapshot({ rows: [
      activity({ activity_id: 'coaching:1', actor: '배우 mix', created_at: '2026-09-20T01:00:00Z' }),
      activity({ activity_id: 'reading:2', feature: 'reading', actor: '배우 mix', created_at: '2026-09-20T02:00:00Z' }),
      activity({ activity_id: 'challenge:3', feature: 'challenge', actor: '배우 mix', created_at: '2026-09-21T02:00:00Z' }),
    ] }), 'day')

    expect(result.actors[0]).toMatchObject({ sessions: 3, lifetime: 3 })
    expect(result.cohorts?.totals).toMatchObject({ practiced: 1, repeat: 1 })
  })
})

describe('통합 퍼널', () => {
  it('서버 signup_d7로 시간 절삭 경계에서도 SQL과 같은 가입 코호트를 적용한다', () => {
    const result = deriveUnifiedOverview(snapshot({
      asOf: '2026-09-24T04:30:00+09:00',
      rows: [
        activity({ activity_id: 'reading:inside', feature: 'reading', actor: 'inside', signup_at: '2026-09-17T04:00:00+09:00', signup_d7: true }),
        activity({ activity_id: 'reading:outside', feature: 'reading', actor: 'outside', signup_at: '2026-09-17T04:00:00+09:00', signup_d7: false }),
      ],
    }), 'week')
    expect(result.available).toBe(true)
    expect(result.reason).toBeNull()
    expect(result.funnels.all[1].users).toBe(2)
    expect(result.funnels.d7[1].users).toBe(1)
    expect(result.funnels.d7App[1].users).toBe(1)
  })


  it('원본 가입 분모를 재사용하고 7일 가입 코호트·최근 이벤트 플랫폼·KST 다른 날을 적용한다', () => {
    const rows = [
      activity({ activity_id: 'coaching:a1', actor: '배우 app-new', created_at: '2026-09-20T01:00:00Z', signup_at: '2026-09-01T00:00:00Z', platform: '웹' }),
      activity({ activity_id: 'reading:a2', feature: 'reading', actor: '배우 app-new', created_at: '2026-09-21T01:00:00Z', signup_at: '2026-09-01T00:00:00Z', platform: '웹' }),
      activity({ activity_id: 'challenge:a3', feature: 'challenge', actor: '배우 app-new', created_at: '2026-09-22T01:00:00Z', signup_at: '2026-09-19T00:00:00Z', platform: '앱' }),
      activity({ activity_id: 'reading:w1', feature: 'reading', actor: '배우 web-new', created_at: '2026-09-23T01:00:00Z', signup_at: '2026-09-18T00:00:00Z', platform: '웹' }),
      activity({ activity_id: 'challenge:w2', feature: 'challenge', actor: '배우 web-new', created_at: '2026-09-23T02:00:00Z', signup_at: '2026-09-18T00:00:00Z', platform: '웹' }),
      activity({ activity_id: 'coaching:o1', actor: '배우 old', created_at: '2026-09-23T03:00:00Z', signup_at: '2026-09-01T00:00:00Z', platform: '앱' }),
    ]
    const result = deriveUnifiedOverview(snapshot({ rows }), 'week')

    expect(result.funnels.all.map((step) => [step.step, step.users])).toEqual([
      ['가입', 16], ['기능 이용', 3], ['2번 이상 이용', 2], ['다른 날 재이용', 1],
    ])
    expect(result.funnels.d7.map((step) => step.users)).toEqual([6, 2, 2, 1])
    expect(result.funnels.allApp.map((step) => step.users)).toEqual([10, 2, 1, 1])
    expect(result.funnels.d7App.map((step) => step.users)).toEqual([4, 1, 1, 1])
    expect(result.funnels.allWeb.map((step) => step.users)).toEqual([6, 1, 1, 0])
    expect(result.funnels.d7Web.map((step) => step.users)).toEqual([2, 1, 1, 0])
    expect(result.funnels.d7[1]).toMatchObject({ rate: 33, fromTop: 33 })
    expect(result.headline).toContain('최근 7일 가입 6명 중 2명(33%)만 기능 이용까지 갔다')
  })

  it('자정 UTC가 달라도 KST 날짜가 같으면 다른 날 재이용으로 세지 않는다', () => {
    const result = deriveUnifiedOverview(snapshot({ rows: [
      activity({ activity_id: 'reading:1', feature: 'reading', actor: '배우 kst', created_at: '2026-09-22T14:50:00Z' }),
      activity({ activity_id: 'challenge:2', feature: 'challenge', actor: '배우 kst', created_at: '2026-09-22T15:10:00Z' }),
      activity({ activity_id: 'coaching:3', actor: '배우 same-kst-day', created_at: '2026-09-22T16:00:00Z' }),
      activity({ activity_id: 'reading:4', feature: 'reading', actor: '배우 same-kst-day', created_at: '2026-09-22T17:00:00Z' }),
    ] }), 'day')

    // 배우 kst는 KST 9/22와 9/23이라 재이용, same-kst-day는 둘 다 KST 9/23이다.
    expect(result.funnels.all.map((step) => step.users)).toEqual([16, 2, 2, 1])
  })

  it('활동 배우가 가입 분모보다 많으면 상한으로 숨기지 않고 해당 퍼널을 unknown으로 둔다', () => {
    const result = deriveUnifiedOverview(snapshot({
      rows: [
        activity({ activity_id: 'reading:a', feature: 'reading', actor: 'a' }),
        activity({ activity_id: 'challenge:b', feature: 'challenge', actor: 'b', status: 'visible' }),
      ],
      funnelCounts: { all: 1, d7: 5, allApp: 1, d7App: 5, allWeb: 0, d7Web: 0 },
    }), 'day')

    expect(result.available).toBe(true)
    expect(result.funnels.all).toEqual([])
    expect(result.funnels.allApp).toEqual([])
    expect(result.funnels.d7.map((step) => step.users)).toEqual([5, 2, 0, 0])
    expect(result.reason).toContain('가입 1명보다 기능 이용 배우 2명이 많아')
  })

  it('시간 단위로 잘린 signup_at이 7일 경계 시간에 걸리면 d7 퍼널을 정확한 값처럼 반환하지 않는다', () => {
    const result = deriveUnifiedOverview(snapshot({
      asOf: '2026-09-24T04:30:00+09:00',
      rows: [
        activity({
          activity_id: 'reading:boundary', feature: 'reading', actor: 'boundary',
          created_at: '2026-09-23T01:00:00Z', signup_at: '2026-09-17T04:00:00+09:00',
        }),
      ],
    }), 'day')

    expect(result.available).toBe(true)
    expect(result.funnels.all).not.toEqual([])
    expect(result.funnels.d7).toEqual([])
    expect(result.funnels.d7App).toEqual([])
    expect(result.reason).toContain('signup_at이 시간 단위라 최근 7일 경계')
  })
})

describe('기존 개요 파생 함수 재사용', () => {
  it('월 비교는 세 기능 통합 이력을 사용하고 as_of 이후 행은 제외한다', () => {
    const result = deriveUnifiedOverview(snapshot({
      rows: [
        activity({ activity_id: 'coaching:aug-a', actor: '배우 a', created_at: '2026-08-05T03:00:00Z', signup_at: '2026-08-01T00:00:00Z' }),
        activity({ activity_id: 'reading:aug-b', feature: 'reading', actor: '배우 b', created_at: '2026-08-30T03:00:00Z', signup_at: '2026-08-01T00:00:00Z' }),
        activity({ activity_id: 'challenge:sep-a', feature: 'challenge', actor: '배우 a', created_at: '2026-09-02T03:00:00Z' }),
        activity({ activity_id: 'reading:future', feature: 'reading', actor: '배우 future', created_at: '2026-09-23T19:00:00.001Z' }),
      ],
      dailyActive: [
        { date: '2026-08-20', signups_real: 1, signups_app_real: 1 },
        { date: '2026-09-02', signups_real: 3, signups_app_real: 2 },
      ],
    }), 'month')

    expect(result.trend?.periods.map((period) => period.label)).toEqual(['8월', '9월'])
    expect(result.trend?.periods.map((period) => period.practiced)).toEqual([2, 1])
    expect(result.trend?.previous).toMatchObject({ from: '2026-08-01', to: '2026-08-23', practiced: 1 })
    expect(result.trend?.current).toMatchObject({ from: '2026-09-01', to: '2026-09-23', practiced: 1 })
  })

  it('원본 코칭 sessions·daily_active 사용량 값이 있어도 추이·스프린트·번업은 통합 sessions만 쓴다', () => {
    const legacySessions = Array.from({ length: 20 }, (_, index) => ({
      practice_session_id: `legacy-${index}`,
      created_at: '2026-09-23T01:00:00Z',
      actor: `legacy-${index}`,
      nth: 1,
      total: 1,
      is_team: false,
      platform: '앱',
      device: 'legacy',
      signup_at: '2026-09-01T00:00:00Z',
      status: 'analyzed',
    }))
    const result = deriveUnifiedOverview(snapshot({
      jira: true,
      sessions: legacySessions,
      dailyActive: [{
        date: '2026-09-23', signups_real: 2, signups_app_real: 1,
        sessions: 999, practiced: 999, repeat: 999, coaching_sessions: 999,
      }],
      extraCore: { coaching: { sessions: 999 }, week: { sessions: 999 }, sessions_d7: 999 },
      rows: [
        activity({ activity_id: 'coaching:1', actor: 'a', created_at: '2026-09-19T01:00:00Z' }),
        activity({ activity_id: 'reading:2', feature: 'reading', actor: 'a', created_at: '2026-09-20T01:00:00Z' }),
        activity({ activity_id: 'challenge:3', feature: 'challenge', actor: 'b', created_at: '2026-09-23T01:00:00Z', status: 'visible' }),
      ],
    }), 'day')

    expect(result.trend?.current).toMatchObject({ sessions: 1, practiced: 1, repeat: 0, signups: 2 })
    expect(result.sprint?.goals.find((goal) => goal.key === 'sessions')?.value).toBe(3)
    expect(result.burnup?.days.find((day) => day.date === '2026-09-23')?.actual).toBe(3)
  })

  it('서로 다른 기능을 쓴 같은 배우를 코호트에서 한 명으로 세고 +1주 복귀를 집계한다', () => {
    const result = deriveUnifiedOverview(snapshot({ rows: [
      activity({ activity_id: 'coaching:a0', actor: '배우 a', created_at: '2026-09-08T03:00:00Z', signup_at: '2026-09-01T00:00:00Z' }),
      activity({ activity_id: 'reading:a1', feature: 'reading', actor: '배우 a', created_at: '2026-09-15T03:00:00Z', signup_at: '2026-09-01T00:00:00Z' }),
      activity({ activity_id: 'challenge:b0', feature: 'challenge', actor: '배우 b', created_at: '2026-09-09T03:00:00Z', signup_at: '2026-09-02T00:00:00Z' }),
    ] }), 'week', [{ date: '2026-09-10', sha: 'x', title: '통합', pr: 41 }])

    const first = result.cohorts?.cohorts[0]
    expect(first).toMatchObject({ week: '2026-09-07', practiced: 2, repeat: 1 })
    expect(first?.cells.map((cell) => cell.count)).toEqual([2, 1, 0])
    expect(first?.prompts).toHaveLength(1)
    expect(result.cohorts?.totals.practiced).toBe(2)
    expect(result.nextWeek).toEqual({ count: 1, base: 2, pct: 50 })
  })
})

describe('과거 추이 탐색', () => {
  it('최근 KPI를 유지하며 세 기능 전체 과거 기록을 제공하고 팀은 제외한다', () => {
    const s = snapshot({ rows: [
      activity({ feature: 'reading', created_at: '2026-06-03T00:00:00Z', actor: 'old' }),
      activity({ feature: 'challenge', created_at: '2026-07-12T00:00:00Z', actor: 'challenge' }),
      activity({ created_at: '2026-09-23T00:00:00Z', actor: 'new' }),
      { ...activity({ created_at: '2026-01-01T00:00:00Z', actor: 'team' }), is_team: true },
    ], dailyActive: [{ date: '2026-09-20', signups_real: 3, signups_app_real: 2 }] })
    const day = deriveUnifiedOverview(s, 'day').trend!
    expect(day.periods).toHaveLength(30)
    expect(day.history[0].from).toBe('2026-06-03')
    expect(day.history[0].sessions).toBe(1)
    expect(day.history[0].signups).toBeNull()
    expect(day.history.at(-1)).toEqual(day.current)
    expect(day.history.slice(-30)).toEqual(day.periods)
    expect(day.current.sessions).toBe(1)
    for (const unit of ['week', 'month'] as const) {
      const trend = deriveUnifiedOverview(s, unit).trend!
      expect(trend.history[0].from <= '2026-06-03').toBe(true)
      expect(trend.history.at(-1)).toEqual(trend.current)
    }
  })
})

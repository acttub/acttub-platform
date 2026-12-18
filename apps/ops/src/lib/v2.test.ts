import { describe, expect, it } from 'vitest'
import {
  biggestDrop,
  closeReasonLabel,
  coachOutcome,
  deriveActors,
  deriveAlerts,
  deriveBurnup,
  deriveDaily,
  deriveGrouped,
  deriveCohorts,
  deriveRetention,
  parseRetentionBy,
  parseCohortUnit,
  nextWeekReturn,
  mondayOf,
  parseGroupParams,
  deriveWeekly,
  deriveCoaching,
  deriveDataQuality,
  deriveSprint,
  deriveWeek,
  funnelFrom,
  parseSprintGoal,
  parseUnit,
  periodsFor,
  deriveTrend,
  coreClock,
  deriveFeatures,
  privateEntryCount,
  recentChallengeEntries,
  addDays,
  type SessionRow,
} from './v2'

const AS_OF = '2026-09-24T04:00+09:00'

function row(partial: Partial<SessionRow>): SessionRow {
  return {
    practice_session_id: partial.practice_session_id ?? Math.random().toString(36).slice(2),
    created_at: '2026-09-23T03:00:00+00:00',
    actor: '배우 a',
    nth: 1,
    total: 1,
    is_team: false,
    platform: '앱',
    device: '안드로이드 앱',
    signup_at: '2026-09-22T00:00:00+00:00',
    status: 'analyzed',
    coach_session_id: 'c1',
    coach_status: 'closed',
    close_reason: null,
    turns_actor: 5,
    ...partial,
  }
}

function snapshot(sessions: SessionRow[], extra: Record<string, any> = {}) {
  return {
    generated_at: '2026-09-24T10:30:00+09:00',
    sections: {
      core: { ok: true, data: { as_of: AS_OF, source: 'backup', sessions, ...extra.core } },
      jira: {
        ok: true,
        data: {
          board_url: 'https://jira.example/board',
          active_sprints: [
            {
              name: 'S14',
              goal: '- 9월 27일까지 1.0 운영 배포\n- 운영 리뷰 10건\n- DAU : 10 / WAU : 100 / 총 세션수 : 150',
              start_date: '2026-09-23T06:08:15.158Z',
              end_date: '2026-10-07T03:57:32.000Z',
              total: 21,
              done: 0,
              incomplete: 21,
              board: [{ status: '진행 중', tickets: [{}, {}] }],
            },
          ],
        },
      },
      ...extra.sections,
    },
  }
}

describe('parseSprintGoal', () => {
  it('Jira 스프린트 목표 문장에서 숫자와 마감을 뽑는다', () => {
    const goal = parseSprintGoal('- 9월 27일까지 1.0 운영 배포\n- 운영 리뷰 10건\n- DAU : 10 / WAU : 100 / 총 세션수 : 150', '2026-09-23')
    expect(goal).toEqual({ dau: 10, wau: 100, sessions: 150, reviews: 10, deadline: { day: '2026-09-27', label: '1.0 운영 배포' } })
  })
  it('없는 항목은 null', () => {
    expect(parseSprintGoal('그냥 열심히', '2026-09-23')).toEqual({ dau: null, wau: null, sessions: null, reviews: null, deadline: null })
  })
})

describe('deriveSprint', () => {
  it('수집기 sprint_goal 이 아니라 Jira 활성 스프린트를 쓴다', () => {
    const sprint = deriveSprint(snapshot([row({})], { core: { sprint_goal: { sprint: 'S13' } } }))!
    expect(sprint.name).toBe('S14')
    expect(sprint.goals.map((goal) => goal.key)).toEqual(['dau', 'wau', 'sessions', 'reviews', 'deadline'])
    expect(sprint.goals.find((goal) => goal.key === 'deadline')?.note).toBe('D-3')
  })
  it('팀 세션은 목표에 넣지 않는다', () => {
    const sprint = deriveSprint(snapshot([row({ actor: 'a' }), row({ actor: 't', is_team: true })]))!
    expect(sprint.goals.find((goal) => goal.key === 'sessions')?.value).toBe(1)
    expect(sprint.goals.find((goal) => goal.key === 'wau')?.value).toBe(1)
  })
})

describe('deriveWeek', () => {
  it('as_of 앞 7일과 그 전 7일을 비교하고, 2번 이상 연습한 사람을 센다', () => {
    const week = deriveWeek(
      snapshot([
        row({ actor: 'a', created_at: '2026-09-23T10:00:00+00:00' }),
        row({ actor: 'a', created_at: '2026-09-22T10:00:00+00:00' }),
        row({ actor: 'b', created_at: '2026-09-20T10:00:00+00:00' }),
        row({ actor: 'c', created_at: '2026-09-12T10:00:00+00:00' }),
        row({ actor: 'z', created_at: '2026-09-23T19:30:00+00:00' }), // as_of 뒤 — 빼야 한다
      ])
    )
    expect(week.practiced).toEqual({ value: 2, prev: 1 })
    expect(week.repeat).toEqual({ value: 1, prev: 0 })
    expect(week.sessions).toEqual({ value: 3, prev: 1 })
  })
})

describe('funnel', () => {
  const rows = [
    { step: '가입', users: 22, users_real: 21 },
    { step: '업로드 확정', users: 4, users_real: 4 },
    { step: '연습 세션', users: 4, users_real: 4 },
    { step: '대화 마무리', users: 3, users_real: 3 },
    { step: '놓친 생각 말함', users: 0, users_real: 0 },
  ]
  it('팀 제외 값을 쓰고, 항상 0인 자기 문장 단계는 퍼널에서 뺀다', () => {
    const steps = funnelFrom(rows)
    expect(steps.map((step) => step.users)).toEqual([21, 4, 4, 3])
    expect(steps[1]).toMatchObject({ label: '영상 업로드', rate: 19, fromTop: 19 })
  })
  it('가장 많이 잃는 단계를 고른다', () => {
    const drop = biggestDrop(funnelFrom(rows))!
    expect(drop.to.step).toBe('업로드 확정')
    expect(drop.lost).toBe(17)
  })
})

describe('coaching', () => {
  it('열린 채 남은 대화는 "대화 중 멈춤"이다', () => {
    expect(coachOutcome(row({ coach_status: 'open' })).label).toBe('대화 중 멈춤')
    expect(coachOutcome(row({ status: 'failed' })).label).toBe('분석 실패')
    expect(coachOutcome(row({ coach_session_id: null })).label).toBe('대화 안 시작')
  })
  it('정상 완료와 입력 거절, 시스템 실패, 사유 불명을 따로 집계한다', () => {
    expect(coachOutcome(row({ close_reason: 'purpose_closed' }))).toEqual({ label: '목적별 코칭 완료', level: 'good' })
    expect(coachOutcome(row({ close_reason: 'input_rejected' }))).toEqual({ label: '입력 거절', level: 'warn' })
    expect(coachOutcome(row({ close_reason: 'system_failure' }))).toEqual({ label: '종료 응답 생성 실패', level: 'bad' })
    expect(coachOutcome(row({ close_reason: 'unknown' }))).toEqual({ label: '종료 사유 불명', level: 'warn' })
    // 기존 사유와 우선순위는 그대로다.
    expect(coachOutcome(row({ close_reason: 'exhausted' }))).toEqual({ label: '코치가 마무리', level: 'good' })
    expect(coachOutcome(row({ close_reason: 'limit' }))).toEqual({ label: '턴 한도로 끝', level: 'info' })
    expect(coachOutcome(row({ close_reason: 'user_ended' }))).toEqual({ label: '배우가 끝냄', level: 'info' })
    expect(coachOutcome(row({ close_reason: null }))).toEqual({ label: '마무리', level: 'good' })
    expect(coachOutcome(row({ status: 'failed', close_reason: 'system_failure' })).label).toBe('분석 실패')
    expect(coachOutcome(row({ coach_status: 'open', close_reason: 'unknown' })).label).toBe('대화 중 멈춤')

    const coaching = deriveCoaching(snapshot([
      row({ close_reason: 'purpose_closed' }),
      row({ close_reason: 'input_rejected' }),
      row({ close_reason: 'system_failure' }),
      row({ close_reason: 'unknown' }),
      row({ close_reason: 'unknown' }),
      row({ close_reason: 'exhausted' }),
    ]), null)
    expect(Object.fromEntries(coaching.outcomes.map((outcome) => [outcome.label, outcome.count]))).toEqual({
      '목적별 코칭 완료': 1,
      '입력 거절': 1,
      '종료 응답 생성 실패': 1,
      '종료 사유 불명': 2,
      '코치가 마무리': 1,
    })
  })
  it('종료 사유 표시 이름은 아는 값만 바꾸고 나머지는 그대로 둔다', () => {
    expect(closeReasonLabel('purpose_closed')).toBe('목적별 코칭 완료')
    expect(closeReasonLabel('input_rejected')).toBe('입력 거절')
    expect(closeReasonLabel('system_failure')).toBe('종료 응답 생성 실패')
    expect(closeReasonLabel('unknown')).toBe('종료 사유 불명')
    expect(closeReasonLabel('gap_stated')).toBe('gap_stated')
    expect(closeReasonLabel('진행 중')).toBe('진행 중')
    expect(closeReasonLabel('사유 없음')).toBe('사유 없음')
    expect(closeReasonLabel('constructor')).toBe('constructor')
    expect(closeReasonLabel(null)).toBe('')
  })
  it('마무리율은 코치 대화가 있는 세션 기준', () => {
    const coaching = deriveCoaching(snapshot([row({}), row({ coach_status: 'open' }), row({ coach_session_id: null })]), null)
    expect(coaching).toMatchObject({ sessions: 3, withCoach: 2, closed: 1, stuck: 1, closeRate: 50 })
  })
  it('이번 주 배우는 사람 단위로 묶는다', () => {
    const actors = deriveActors(snapshot([row({ actor: 'a' }), row({ actor: 'a', created_at: '2026-09-23T05:00:00+00:00' }), row({ actor: 'b' })]))
    expect(actors).toHaveLength(2)
    expect(actors.find((actor) => actor.actor === 'a')?.sessions).toBe(2)
  })
})

describe('alerts', () => {
  const now = new Date('2026-09-24T10:40:00+09:00').getTime()
  it('앱이 센 분석 실패가 서버 기록보다 많으면 경고한다', () => {
    const alerts = deriveAlerts(
      snapshot([row({})], { sections: { app: { ok: true, data: { analysis: { d7: { failed: 11 } } } } } }),
      [],
      now
    )
    expect(alerts[0]).toMatchObject({ level: 'bad', title: '앱 분석 실패 11건 · 서버 기록은 0건' })
  })
  it('수집이 45분 넘게 멈추면 경고한다', () => {
    const alerts = deriveAlerts(snapshot([]), [], new Date('2026-09-24T12:00:00+09:00').getTime())
    expect(alerts.map((alert) => alert.title)).toContain('수집이 멈췄다')
  })
  it('정상이면 비어 있다', () => {
    expect(deriveAlerts(snapshot([row({})]), [], now)).toEqual([])
  })
  it('수집기 스프린트 목표가 Jira 와 다르면 데이터 품질에 적는다', () => {
    const quality = deriveDataQuality(snapshot([], { core: { sprint_goal: { sprint: 'S13' } } }))
    expect(quality[0].title).toBe('수집기 스프린트 목표가 S13에 멈춤')
  })
})

describe('charts', () => {
  const rows = [
    row({ actor: 'a', created_at: '2026-09-23T03:00:00+00:00', coach_status: 'closed' }),
    row({ actor: 'a', created_at: '2026-09-22T03:00:00+00:00', coach_status: 'open' }),
    row({ actor: 'b', created_at: '2026-09-10T03:00:00+00:00' }),
  ]
  it('주간은 as_of 에서 7일씩 끊고 결과를 나눈다', () => {
    const weekly = deriveWeekly(snapshot(rows), 3)
    expect(weekly.map((week) => week.practiced)).toEqual([0, 1, 1])
    expect(weekly[2]).toMatchObject({ repeat: 1, closed: 1, stuck: 1, closeRate: 50 })
  })
  it('가입 데이터가 없는 주는 0이 아니라 null', () => {
    expect(deriveWeekly(snapshot(rows), 2)[0].signups).toBe(null)
  })
  it('일별은 as_of 전날까지, 날짜마다 연습한 배우를 센다', () => {
    const daily = deriveDaily(snapshot(rows), 3)
    expect(daily.map((day) => day.date)).toEqual(['2026-09-21', '2026-09-22', '2026-09-23'])
    expect(daily.map((day) => day.practiced)).toEqual([0, 1, 1])
  })
  it('일별 재방문은 그날 전에도 연습한 배우, 2번 이상은 그날 세션 2개 이상', () => {
    const more = [
      ...rows,
      row({ actor: 'c', created_at: '2026-09-23T05:00:00+00:00' }),
      row({ actor: 'c', created_at: '2026-09-23T06:00:00+00:00' }),
    ]
    const daily = deriveDaily(snapshot(more), 3)
    expect(daily.map((day) => day.practiced)).toEqual([0, 1, 2])
    expect(daily.map((day) => day.returning)).toEqual([0, 0, 1])
    expect(daily.map((day) => day.repeat)).toEqual([0, 0, 1])
  })
  it('번업은 스프린트 시작부터 누적하고 목표 페이스를 긋는다', () => {
    const burnup = deriveBurnup(snapshot(rows))!
    expect(burnup.days[0]).toMatchObject({ date: '2026-09-23', actual: 1, pace: 10 })
    expect(burnup.days[1].actual).toBe(1)
    expect(burnup.days[2].actual).toBe(null)
    expect(burnup.days.at(-1)?.pace).toBe(150)
  })
})

describe('grouped', () => {
  const rows = [
    row({ actor: 'a', platform: '앱', created_at: '2026-09-23T03:00:00+00:00', nth: 2, total: 2 }),
    row({ actor: 'a', platform: '앱', created_at: '2026-09-22T03:00:00+00:00', nth: 1, total: 2 }),
    row({ actor: 'b', platform: '웹', device: '맥', created_at: '2026-09-22T05:00:00+00:00', coach_status: 'open' }),
  ]
  it('주소 값이 이상하면 기본값, 가입은 앱/웹으로만 묶는다', () => {
    expect(parseGroupParams(new URLSearchParams('g_by=zzz&g_unit=month'))).toEqual({ metric: 'actors', unit: 'week', by: 'platform', platform: 'all' })
    expect(parseGroupParams(new URLSearchParams('g_metric=signups&g_by=device')).by).toBe('platform')
  })
  it('사람은 한 칸에 한 번만 센다', () => {
    const data = deriveGrouped(snapshot(rows), parseGroupParams(new URLSearchParams('g_by=platform')))
    expect(data.labels).toHaveLength(10)
    expect(data.groups.map((g) => [g.name, g.recent])).toEqual([['앱', 1], ['웹', 1]])
  })
  it('세션은 건수로, 대화 결과로 묶는다', () => {
    const data = deriveGrouped(snapshot(rows), parseGroupParams(new URLSearchParams('g_metric=sessions&g_by=outcome')))
    expect(data.groups.map((g) => [g.name, g.total])).toEqual([['마무리', 2], ['대화 중 멈춤', 1]])
  })
  it('플랫폼으로 거른다', () => {
    const data = deriveGrouped(snapshot(rows), parseGroupParams(new URLSearchParams('g_metric=sessions&g_by=device&g_plat=웹')))
    expect(data.groups.map((g) => g.name)).toEqual(['맥'])
  })
  it('일 단위는 42칸', () => {
    expect(deriveGrouped(snapshot(rows), parseGroupParams(new URLSearchParams('g_unit=day'))).labels).toHaveLength(42)
  })
})

describe('cohorts', () => {
  it('주는 월요일에 시작한다(KST)', () => {
    expect(mondayOf('2026-09-24')).toBe('2026-09-21')
    expect(mondayOf('2026-09-21')).toBe('2026-09-21')
    expect(mondayOf('2026-09-20')).toBe('2026-09-14')
  })
  it('첫 연습한 주로 묶고, 이후 주차마다 다시 온 사람을 센다', () => {
    const rows = [
      row({ actor: 'a', created_at: '2026-09-08T03:00:00+00:00' }), // 9/7주
      row({ actor: 'a', created_at: '2026-09-15T03:00:00+00:00' }), // 9/14주 (+1)
      row({ actor: 'a', created_at: '2026-09-22T03:00:00+00:00' }), // 9/21주 (+2, 진행 중)
      row({ actor: 'b', created_at: '2026-09-09T03:00:00+00:00' }), // 9/7주, 안 돌아옴
    ]
    const data = deriveCohorts(snapshot(rows), 'first', [{ date: '2026-09-10', sha: 'x', title: 'p', pr: 1 }])
    const first = data.cohorts[0]
    expect(first.week).toBe('2026-09-07')
    expect(first.cells.map((cell) => cell.count)).toEqual([2, 1, 1])
    expect(first.cells.map((cell) => cell.pct)).toEqual([100, 50, 50])
    expect(first.cells[2].partial).toBe(true)
    expect(first.now).toBe(1)
    expect(first.prompts).toHaveLength(1)
    expect(data.cohorts.map((cohort) => cohort.week)).toEqual(['2026-09-07', '2026-09-14', '2026-09-21'])
  })
  it('일 단위는 첫 연습한 날로 묶고 +1일, +2일 … 그날 다시 온 사람을 센다', () => {
    const rows = [
      row({ actor: 'a', created_at: '2026-09-21T03:00:00+00:00' }), // 9/21
      row({ actor: 'a', created_at: '2026-09-22T03:00:00+00:00' }), // +1일
      row({ actor: 'b', created_at: '2026-09-21T05:00:00+00:00' }), // 9/21, 안 돌아옴
      row({ actor: 'c', created_at: '2026-09-01T03:00:00+00:00' }), // 28일 창 밖
    ]
    const data = deriveCohorts(snapshot(rows), 'first', [], 'day', 7)
    expect(data.unit).toBe('day')
    expect(data.cohorts.map((cohort) => cohort.week)).toEqual(['2026-09-18', '2026-09-19', '2026-09-20', '2026-09-21', '2026-09-22', '2026-09-23', '2026-09-24'])
    const first = data.cohorts.find((cohort) => cohort.week === '2026-09-21')!
    expect(first.label).toBe('9/21 월')
    expect(first.cells.map((cell) => cell.count)).toEqual([2, 1, 0, 0])
    expect(first.cells[3].partial).toBe(true)
    expect(data.totals.practiced).toBe(3)
    expect(nextWeekReturn(data)).toEqual({ count: 1, base: 2, pct: 50 })
  })
  it('주소 c_unit 이 이상하면 주 단위', () => {
    expect(parseCohortUnit(new URLSearchParams('c_unit=day'))).toBe('day')
    expect(parseCohortUnit(new URLSearchParams('c_unit=month'))).toBe('week')
  })
  it('가입 기준은 가입 수를 모르는 주의 크기를 null 로 둔다', () => {
    const data = deriveCohorts(snapshot([row({ actor: 'a', signup_at: '2026-09-01T00:00:00+00:00' })]), 'signup')
    expect(data.cohorts[0].size).toBe(null)
    expect(data.cohorts[0].practiced).toBe(1)
  })
})

describe('nextWeekReturn', () => {
  it('다음 주가 끝난 코호트만 인원 가중으로 센다', () => {
    const rows = [
      row({ actor: 'a', created_at: '2026-09-01T03:00:00+00:00' }),
      row({ actor: 'a', created_at: '2026-09-08T03:00:00+00:00' }),
      row({ actor: 'b', created_at: '2026-09-02T03:00:00+00:00' }),
      row({ actor: 'c', created_at: '2026-09-15T03:00:00+00:00' }), // 다음 주(9/21주)가 진행 중 — 빠진다
    ]
    expect(nextWeekReturn(deriveCohorts(snapshot(rows), 'first'))).toEqual({ count: 1, base: 2, pct: 50 })
  })
})

describe('개요 일 / 주 / 달 묶기', () => {
  const at = (day: string, hour = 12) => new Date(`${day}T${String(hour).padStart(2, '0')}:00:00+09:00`).toISOString()
  const daily = (days: Array<[string, number, number]>) => days.map(([date, signups, app]) => ({ date, signups_real: signups, signups_app_real: app }))

  it('주소 값이 없거나 이상하면 일 단위', () => {
    expect(parseUnit(new URLSearchParams(''))).toBe('day')
    expect(parseUnit(new URLSearchParams('unit=year'))).toBe('day')
    expect(parseUnit(new URLSearchParams('unit=week'))).toBe('week')
    expect(parseUnit(new URLSearchParams('unit=month'))).toBe('month')
  })

  it('칸은 겹치지 않고 기준일로 끝난다 · 이번 달은 덜 찬 칸', () => {
    expect(periodsFor('2026-09-23', 'day', 3).map((p) => p.from)).toEqual(['2026-09-21', '2026-09-22', '2026-09-23'])
    const weeks = periodsFor('2026-09-23', 'week', 2)
    expect(weeks.map((p) => [p.from, p.to])).toEqual([['2026-09-10', '2026-09-16'], ['2026-09-17', '2026-09-23']])
    const months = periodsFor('2026-09-23', 'month', 3)
    expect(months.map((p) => [p.label, p.from, p.to, p.partial])).toEqual([
      ['7월', '2026-07-01', '2026-07-31', false],
      ['8월', '2026-08-01', '2026-08-31', false],
      ['9월', '2026-09-01', '2026-09-23', true],
    ])
  })

  it('일 단위는 기준일(as_of 전날) 하루를 그 전날과 비교한다', () => {
    const rows = [
      row({ actor: '배우 a', created_at: at('2026-09-23', 10) }),
      row({ actor: '배우 a', created_at: at('2026-09-23', 20) }),
      row({ actor: '배우 b', created_at: at('2026-09-22') }),
      row({ actor: '배우 c', created_at: at('2026-09-24', 2) }), // as_of 날 새벽 — 아직 안 센다
    ]
    const t = deriveTrend(snapshot(rows, { core: { daily_active: daily([['2026-09-22', 2, 1], ['2026-09-23', 5, 4]]) } }), 'day')
    expect(t.periods).toHaveLength(30)
    expect(t.current).toMatchObject({ from: '2026-09-23', practiced: 1, repeat: 1, sessions: 2, signups: 5, signupsApp: 4, signupsWeb: 1 })
    expect(t.previous).toMatchObject({ from: '2026-09-22', practiced: 1, sessions: 1, signups: 2 })
  })

  it('주 단위는 7일씩 10칸', () => {
    const rows = [row({ actor: '배우 a', created_at: at('2026-09-17') }), row({ actor: '배우 b', created_at: at('2026-09-16') })]
    const t = deriveTrend(snapshot(rows), 'week')
    expect(t.periods).toHaveLength(10)
    expect(t.current).toMatchObject({ from: '2026-09-17', to: '2026-09-23', practiced: 1 })
    expect(t.previous).toMatchObject({ from: '2026-09-10', to: '2026-09-16', practiced: 1 })
  })

  it('달 단위는 첫 데이터가 있는 달부터, 지난달은 같은 날수만큼 비교 · 가입 기록이 없는 달은 null', () => {
    const rows = [
      row({ actor: '배우 a', created_at: at('2026-08-05') }),
      row({ actor: '배우 b', created_at: at('2026-08-30') }), // 지난달 같은 기간(8/1~8/23) 밖
      row({ actor: '배우 a', created_at: at('2026-09-02') }),
    ]
    const t = deriveTrend(snapshot(rows, { core: { daily_active: daily([['2026-08-20', 1, 1], ['2026-09-02', 3, 2]]) } }), 'month')
    expect(t.periods.map((p) => p.label)).toEqual(['8월', '9월'])
    expect(t.periods.map((p) => p.practiced)).toEqual([2, 1])
    expect(t.previous).toMatchObject({ from: '2026-08-01', to: '2026-08-23', practiced: 1 })
    expect(t.periods[0].signups).toBeNull()
    expect(t.current.signups).toBe(3)
    expect(t.words.prevShort).toBe('지난달 같은 기간')
  })
})

describe('운영 DB 바로 읽기', () => {
  it('live 코어는 지금 시각이 기준이라 일 단위 기준일이 어제가 된다', () => {
    const snap = snapshot([], { core: { source: 'live', as_of: '2026-09-26T01:50+09:00' } })
    const clock = coreClock(snap)
    expect(clock.basisDay).toBe('2026-09-25')
    expect(clock.source).toBe('운영 DB 9/26 01:50 기준')
  })

  it('바로 읽기가 실패해 백업 값을 보면 알린다', () => {
    const snap = snapshot([], { core: { live_error: '운영 API ops-core HTTP 404' } })
    const alerts = deriveAlerts(snap, [], new Date('2026-09-24T10:30:00+09:00').getTime())
    expect(alerts.map((alert) => alert.title)).toContain('운영 DB 바로 읽기 실패 · 백업 값을 보는 중')
  })
})

describe('기능별 사용', () => {
  it('운영 API 가 features 를 안 주면 null', () => {
    expect(deriveFeatures(snapshot([]))).toBeNull()
  })

  it('비율을 계산하고 일별은 최근 N일만 남긴다', () => {
    const daily = Array.from({ length: 42 }, (_, i) => ({ date: addDays('2026-08-15', i), sessions: i === 41 ? 2 : 0 }))
    const features = {
      reading: {
        sessions: { total: 10, completed: 3, stopped: 1, quiz: 5, recorded: 2 },
        recordings: { matched: 3, unmatched: 1 },
        daily,
      },
      feedback: { ratings: { helpful: 3, not_helpful: 1 }, exit_survey: { total: 4, answered: 1 } },
    }
    const f = deriveFeatures(snapshot([], { core: { features } }), 30)!
    expect(f.reading.completionRate).toBe(75)
    expect(f.reading.quizShare).toBe(50)
    expect(f.reading.recordShare).toBe(20)
    expect(f.reading.matchRate).toBe(75)
    expect(f.reading.daily).toHaveLength(30)
    expect(f.reading.daily.at(-1).sessions).toBe(2)
    expect(f.feedback.helpfulRate).toBe(75)
    expect(f.feedback.answeredRate).toBe(25)
    expect(f.challenges.daily).toEqual([])
    expect(f.challenges.privateEntries).toBeNull()
    expect(f.challenges.recentEntries).toBeNull()
  })

  it('비공개 참여작 수는 private 우선, 없으면 total - public, 둘 다 없으면 null', () => {
    expect(privateEntryCount({ total: 2, public: 1, private: 1 })).toBe(1)
    expect(privateEntryCount({ total: 2, public: 1 })).toBe(1)
    expect(privateEntryCount({ total: 3, public: 5 })).toBe(0)
    expect(privateEntryCount({ total: 2 })).toBeNull()
    expect(privateEntryCount(null)).toBeNull()
  })

  it('참여작 목록은 운영 API 가 안 주면 null, 주면 화면 행으로 바꾼다', () => {
    expect(recentChallengeEntries(undefined)).toBeNull()
    expect(recentChallengeEntries([])).toEqual([])
    const rows = recentChallengeEntries([{
      entry_id: 'abcd1234', challenge_id: 'ef567890', challenge_origin: 'member', actor: '배우 0badf00d',
      visibility: 'private', status: 'visible', has_video: true, created_at: '2026-09-28T11:20:00.000000Z',
      published_at: null, views: 0, likes: 1, comments: null, ai_report: null,
    }, null])!
    expect(rows).toHaveLength(1)
    expect(rows[0]).toEqual({
      entryId: 'abcd1234', challengeId: 'ef567890', challengeOrigin: 'member', actor: '배우 0badf00d',
      visibility: 'private', status: 'visible', hasVideo: true, createdAt: '2026-09-28T11:20:00.000000Z',
      publishedAt: null, views: 0, likes: 1, comments: 0, aiReport: null,
    })
    const f = deriveFeatures(snapshot([], { core: { features: { challenges: {
      entries: { total: 2, public: 1, private: 1 },
      recent_entries: [{ entry_id: 'a', visibility: 'private' }],
    } } } }), 30)!
    expect(f.challenges.privateEntries).toBe(1)
    expect(f.challenges.recentEntries).toHaveLength(1)
  })
})

describe('리텐션(접속일)', () => {
  const signup = (day: string, days: string[]) => ({ actor: 'x', signup_at: `${day}T01:00:00.000000Z`, active_days: days })
  const rows = [
    signup('2026-09-03', ['2026-09-10']), // 가장 이른 접속일 9/10 → 기록 시작 9/11, 이 사람의 주는 안 보인다
    signup('2026-09-15', ['2026-09-15', '2026-09-22']),
    signup('2026-09-16', ['2026-09-16']),
    signup('2026-09-17', []), // 탈퇴로 접속일이 지워진 가입 — 분모에서도 뺀다
    signup('2026-09-22', ['2026-09-22', '2026-09-23']),
  ]
  it('접속일을 아직 안 주면 이유와 함께 비운다', () => {
    expect(deriveRetention(snapshot([], { core: { signup_rows: [{ actor: 'x', signup_at: '2026-09-15T01:00:00Z' }] } })).status).toBe('unavailable')
    expect(deriveRetention(snapshot([])).status).toBe('unavailable')
  })
  it('주 단위는 가입한 주로 묶고, 기록 시작 전 날이 섞인 주는 뺀다', () => {
    const data = deriveRetention(snapshot([], { core: { signup_rows: rows } }), 'week')
    if (data.status !== 'ready') throw new Error('ready 여야 한다')
    expect(data.since).toBe('2026-09-13')
    expect(data.cohorts.map((cohort) => cohort.start)).toEqual(['2026-09-14', '2026-09-21'])
    const first = data.cohorts[0]
    expect(first.size).toBe(2)
    expect(first.cells.map((cell) => cell.count)).toEqual([2, 1])
    expect(first.cells[1].partial).toBe(true)
    expect(first.returned).toBe(1)
    expect(data.next).toEqual({ count: 0, base: 0, pct: null })
  })
  it('코칭·리딩 기준은 그 기능을 처음 쓴 날로 묶고, 다른 기능과 팀은 세지 않는다', () => {
    const act = (actor: string, feature: string, at: string, isTeam = false) => ({ activity_id: `${feature}:${actor}:${at}`, feature, created_at: at, actor, is_team: isTeam })
    const activity_rows = [
      act('a', 'coaching', '2026-09-01T03:00:00Z'), // 9/1 첫 코칭(9/13 전이어도 보인다)
      act('a', 'coaching', '2026-09-09T03:00:00Z'), // +1주
      act('a', 'reading', '2026-09-15T03:00:00Z'), // 리딩은 코칭 기준에서 안 센다
      act('b', 'coaching', '2026-09-02T03:00:00Z'),
      act('t', 'coaching', '2026-09-02T03:00:00Z', true), // 팀
      act('b', 'challenge', '2026-09-08T03:00:00Z'), // 챌린지 업로드는 종합에서만 센다
      act('c', 'challenge', '2026-09-16T03:00:00Z'),
      act('t', 'challenge', '2026-09-16T03:00:00Z', true),
    ]
    const coaching = deriveRetention(snapshot([], { core: { activity_rows } }), 'week', 28, [], 'coaching')
    if (coaching.status !== 'ready') throw new Error('ready 여야 한다')
    expect(coaching.by).toBe('coaching')
    expect(coaching.cohorts[0].start).toBe('2026-08-31')
    expect(coaching.cohorts[0].size).toBe(2)
    expect(coaching.cohorts[0].cells.slice(0, 3).map((cell) => cell.count)).toEqual([2, 1, 0])
    const reading = deriveRetention(snapshot([], { core: { activity_rows } }), 'week', 28, [], 'reading')
    if (reading.status !== 'ready') throw new Error('ready 여야 한다')
    expect(reading.cohorts.map((cohort) => [cohort.start, cohort.size])).toEqual([['2026-09-14', 1], ['2026-09-21', 0]])
    expect(deriveRetention(snapshot([]), 'week', 28, [], 'reading').status).toBe('unavailable')
    const total = deriveRetention(snapshot([], { core: { activity_rows } }), 'week', 28, [], 'total')
    if (total.status !== 'ready') throw new Error('ready 여야 한다')
    expect(total.by).toBe('total')
    expect(total.cohorts.map((cohort) => [cohort.start, cohort.size])).toEqual([['2026-08-31', 2], ['2026-09-07', 0], ['2026-09-14', 1], ['2026-09-21', 0]])
    // a: 코칭 9/1·9/9 + 리딩 9/15, b: 코칭 9/2 + 챌린지 9/8
    expect(total.cohorts[0].cells.slice(0, 3).map((cell) => cell.count)).toEqual([2, 2, 1])
  })
  it('주소의 기준 값이 이상하면 방문', () => {
    expect(parseRetentionBy(new URLSearchParams('c_by=coaching'))).toBe('coaching')
    expect(parseRetentionBy(new URLSearchParams('c_by=total'))).toBe('total')
    expect(parseRetentionBy(new URLSearchParams('c_by=challenge'))).toBe('visit')
  })
  it('일 단위는 가입한 날로 묶고 다음 날이 끝난 코호트만 다음 날 비율에 넣는다', () => {
    const data = deriveRetention(snapshot([], { core: { signup_rows: rows } }), 'day', 7)
    if (data.status !== 'ready') throw new Error('ready 여야 한다')
    expect(data.cohorts[0].start).toBe('2026-09-18')
    const day = data.cohorts.find((cohort) => cohort.start === '2026-09-22')!
    expect(day.label).toBe('9/22 화')
    expect(day.cells.map((cell) => cell.count)).toEqual([1, 1, 0])
    expect(data.next).toEqual({ count: 1, base: 1, pct: 100 })
  })
})

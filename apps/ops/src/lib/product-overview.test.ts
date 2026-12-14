import { describe, expect, it } from 'vitest'
import { deriveProductOverview } from './product-overview'

const AS_OF = '2026-09-24T04:00:00+09:00'

function session(overrides: Record<string, any> = {}) {
  return {
    practice_session_id: overrides.practice_session_id ?? Math.random().toString(36).slice(2),
    created_at: '2026-09-23T03:00:00Z',
    actor: 'actor-a',
    nth: 1,
    total: 1,
    is_team: false,
    platform: '앱',
    device: '안드로이드 앱',
    signup_at: '2026-09-01T00:00:00Z',
    status: 'analyzed',
    ...overrides,
  }
}

function snapshot({
  sessions = [],
  features,
  coreOk = true,
  includeSessions = true,
}: {
  sessions?: any[]
  features?: Record<string, any>
  coreOk?: boolean
  includeSessions?: boolean
} = {}) {
  const core: Record<string, any> = { as_of: AS_OF, source: 'live' }
  if (includeSessions) core.sessions = sessions
  if (features !== undefined) core.features = features
  return {
    generated_at: '2026-09-24T04:05:00+09:00',
    sections: {
      core: { ok: coreOk, data: core },
    },
  }
}

describe('deriveProductOverview 코칭', () => {
  it('팀을 제외하고 actor 기준 중복을 제거하며 (asOf-7일, asOf] 경계와 미래를 지킨다', () => {
    const result = deriveProductOverview(
      snapshot({
        sessions: [
          session({ actor: 'boundary', created_at: '2026-09-17T04:00:00+09:00' }), // 열린 경계라 제외
          session({ actor: 'actor-a', created_at: '2026-09-17T04:00:00.001+09:00' }),
          session({ actor: 'actor-a', created_at: '2026-09-22T12:00:00+09:00' }),
          session({ actor: 'actor-b', created_at: '2026-09-24T04:00:00+09:00' }),
          session({ actor: 'team', is_team: true, created_at: '2026-09-23T12:00:00+09:00' }),
          session({ actor: 'future', created_at: '2026-09-24T04:00:00.001+09:00' }),
        ],
      })
    )

    expect(result.available.coaching).toBe(true)
    expect(result.coaching).toEqual({ users: 2, sessions: 3, completed: null })
  })

  it('일별은 KST asOfDay를 포함한 30일이며 같은 날 배우를 한 번만 센다', () => {
    const result = deriveProductOverview(
      snapshot({
        sessions: [
          session({ actor: 'actor-a', created_at: '2026-09-23T14:50:00Z' }), // KST 9/23
          session({ actor: 'actor-a', created_at: '2026-09-23T15:10:00Z' }), // KST 9/24
          session({ actor: 'actor-a', created_at: '2026-09-23T18:00:00Z' }), // KST 9/24
          session({ actor: 'actor-b', created_at: '2026-09-23T18:30:00Z' }), // KST 9/24
          session({ actor: 'future', created_at: '2026-09-23T19:00:00.001Z' }),
        ],
      })
    )

    expect(result.daily).toHaveLength(30)
    expect(result.daily[0].date).toBe('2026-08-26')
    expect(result.daily.at(-1)).toEqual({
      date: '2026-09-24',
      coachingUsers: 2,
      coachingSessions: 3,
      readingUsers: null,
      readingSessions: null,
      challengeEntries: null,
      challengeViews: null,
    })
    expect(result.daily.find((day) => day.date === '2026-09-23')).toMatchObject({
      coachingUsers: 1,
      coachingSessions: 1,
    })
    expect(result.daily.find((day) => day.date === '2026-09-22')).toMatchObject({
      coachingUsers: 0,
      coachingSessions: 0,
    })
  })

  it('core가 실패했거나 sessions 배열이 없으면 코칭 숫자는 unknown이다', () => {
    const failed = deriveProductOverview(snapshot({ sessions: [session()], coreOk: false }))
    const missing = deriveProductOverview(snapshot({ includeSessions: false }))

    expect(failed.available.coaching).toBe(false)
    expect(failed.coaching).toEqual({ users: null, sessions: null, completed: null })
    expect(failed.daily.at(-1)?.coachingSessions).toBeNull()
    expect(missing.available.coaching).toBe(false)
    expect(missing.coaching.users).toBeNull()
  })
})

describe('deriveProductOverview 기능', () => {
  it('실제 features 구조의 d7 값만 요약하고 누적 completed를 7일 값으로 쓰지 않는다', () => {
    const result = deriveProductOverview(
      snapshot({
        features: {
          reading: {
            sessions: { total: 99, d7: 7, users_d7: 3, completed: 88 },
            daily: [{ date: '2026-09-24', users: 0, sessions: 0, completed: 0 }],
          },
          challenges: {
            challenges: { total: 10, d7: 2, active: 4 },
            entries: { total: 30, d7: 5, users_d7: 2 },
            views: { total: 100, d7: 12, users_d7: 6 },
            daily: [{ date: '2026-09-24', entries: 0, views: 0 }],
          },
        },
      })
    )

    expect(result.available).toEqual({ coaching: true, reading: true, challenges: true })
    expect(result.reading).toEqual({ users: 3, sessions: 7, completed: null })
    expect(result.challenges).toEqual({ users: 2, entries: 5, viewers: 6, views: 12, active: 4 })
    expect(result.daily.at(-1)).toMatchObject({
      readingUsers: 0,
      readingSessions: 0,
      challengeEntries: 0,
      challengeViews: 0,
    })
  })

  it('일별 feature 날짜가 없으면 null이고 실제 0은 보존한다', () => {
    const result = deriveProductOverview(
      snapshot({
        features: {
          reading: {
            sessions: { d7: 0, users_d7: 0 },
            daily: [{ date: '2026-09-23', users: 0, sessions: 0 }],
          },
          challenges: {
            challenges: { active: 0 },
            entries: { d7: 0, users_d7: 0 },
            views: { d7: 0, users_d7: 0 },
            daily: [{ date: '2026-09-23', entries: 0, views: 0 }],
          },
        },
      })
    )

    expect(result.daily.find((day) => day.date === '2026-09-23')).toMatchObject({
      readingUsers: 0,
      readingSessions: 0,
      challengeEntries: 0,
      challengeViews: 0,
    })
    expect(result.daily.find((day) => day.date === '2026-09-24')).toMatchObject({
      readingUsers: null,
      readingSessions: null,
      challengeEntries: null,
      challengeViews: null,
    })
  })

  it('feature section이나 개별 필드가 없으면 unknown이다', () => {
    const result = deriveProductOverview(
      snapshot({
        features: {
          reading: { sessions: { d7: 2 }, daily: [] },
        },
      })
    )

    expect(result.available.reading).toBe(true)
    expect(result.reading).toEqual({ users: null, sessions: 2, completed: null })
    expect(result.available.challenges).toBe(false)
    expect(result.challenges).toEqual({ users: null, entries: null, viewers: null, views: null, active: null })
  })

  it('리딩 참가자는 일별 사용자 수를 합치지 않고 users_d7을 그대로 쓴다', () => {
    const result = deriveProductOverview(
      snapshot({
        features: {
          reading: {
            sessions: { d7: 4, users_d7: 2 },
            daily: [
              { date: '2026-09-22', users: 2, sessions: 2 },
              { date: '2026-09-23', users: 2, sessions: 2 },
            ],
          },
        },
      })
    )

    expect(result.reading.users).toBe(2)
    expect(result.reading.sessions).toBe(4)
  })
})

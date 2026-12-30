import { describe, expect, it } from 'vitest'
import { snapshot } from '../test/snapshot'
import { addDays } from './days'
import { deriveFeatures, privateEntryCount, recentChallengeEntries } from './features'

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

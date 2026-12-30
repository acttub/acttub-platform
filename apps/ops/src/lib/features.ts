/** 기능별 사용 (SOMA-570). */
import { dataOf, pct, type SnapshotLike } from './snapshot'

const n0 = (value: unknown): number => (typeof value === 'number' && Number.isFinite(value) ? value : 0)
const isNum = (value: unknown): value is number => typeof value === 'number' && Number.isFinite(value)

/** 비공개 참여작 수. `private` 가 있으면 그대로, 없으면 `total - public`, 그것도 못 구하면 null. */
export function privateEntryCount(entries: any): number | null {
  if (!entries || typeof entries !== 'object') return null
  if (isNum(entries.private)) return entries.private
  if (isNum(entries.total) && isNum(entries.public)) return Math.max(0, entries.total - entries.public)
  return null
}

export interface ChallengeEntryRow {
  entryId: string
  challengeId: string
  challengeOrigin: string
  actor: string
  visibility: 'public' | 'private' | string
  status: string
  hasVideo: boolean
  createdAt: string
  publishedAt: string | null
  views: number
  likes: number
  comments: number
  aiReport: string | null
}

/**
 * 운영 API 의 `features.challenges.recent_entries` 를 화면 행으로 바꾼다.
 * 배열이 아니면(배포 전 · 백업 폴백) null 을 돌려 "아직 안 옴"과 "0건"을 구분한다.
 */
export function recentChallengeEntries(list: unknown): ChallengeEntryRow[] | null {
  if (!Array.isArray(list)) return null
  return list
    .filter((row) => row && typeof row === 'object')
    .map((row: any) => ({
      entryId: String(row.entry_id ?? ''),
      challengeId: String(row.challenge_id ?? ''),
      challengeOrigin: String(row.challenge_origin ?? ''),
      actor: String(row.actor ?? ''),
      visibility: String(row.visibility ?? ''),
      status: String(row.status ?? ''),
      hasVideo: row.has_video === true,
      createdAt: String(row.created_at ?? ''),
      publishedAt: typeof row.published_at === 'string' ? row.published_at : null,
      views: n0(row.views),
      likes: n0(row.likes),
      comments: n0(row.comments),
      aiReport: typeof row.ai_report === 'string' ? row.ai_report : null,
    }))
}

/**
 * 운영 API ops-core 의 `features` 를 화면 모델로 바꾼다. 전부 팀 제외 값이다.
 * 운영 API 가 아직 이 묶음을 주지 않으면(배포 전 · 백업 폴백) null.
 */
export function deriveFeatures(snapshot: SnapshotLike, days = 30) {
  const core = dataOf(snapshot, 'core')
  const f = core?.features
  if (!f || typeof f !== 'object') return null
  const tail = (list: any) => (Array.isArray(list) ? list.slice(-days) : [])
  const reading = f.reading ?? {}
  const challenges = f.challenges ?? {}
  const feedback = f.feedback ?? {}
  const rs = reading.sessions ?? {}
  const finished = n0(rs.completed) + n0(rs.stopped)
  const rec = reading.recordings ?? {}
  const judged = n0(rec.matched) + n0(rec.unmatched)
  const ratings = feedback.ratings ?? {}
  const rated = n0(ratings.helpful) + n0(ratings.not_helpful)
  const survey = feedback.exit_survey ?? {}
  const entries = challenges.entries ?? {}
  return {
    reading: {
      scripts: reading.scripts ?? {},
      sessions: rs,
      recordings: rec,
      memorization: reading.memorization ?? {},
      completionRate: pct(n0(rs.completed), finished),
      quizShare: pct(n0(rs.quiz), n0(rs.total)),
      recordShare: pct(n0(rs.recorded), n0(rs.total)),
      matchRate: pct(n0(rec.matched), judged),
      daily: tail(reading.daily),
    },
    challenges: {
      challenges: challenges.challenges ?? {},
      entries,
      // 비공개 참여작 수(SOMA-578). 운영 API 가 private 를 직접 주면 그 값, 아니면 total - public 로 되살린다.
      // 둘 다 없으면 null — 0 으로 읽으면 "비공개 없음"으로 오해한다.
      privateEntries: privateEntryCount(entries),
      // 참여작별 목록(SOMA-578). 운영 API 가 아직 안 주면 null(빈 배열과 구분한다 — 배포 전인지 정말 0건인지).
      recentEntries: recentChallengeEntries(challenges.recent_entries),
      likes: challenges.likes ?? {},
      comments: challenges.comments ?? {},
      saves: challenges.saves ?? {},
      views: challenges.views ?? {},
      reports: challenges.reports ?? {},
      aiReports: challenges.ai_reports ?? {},
      daily: tail(challenges.daily),
    },
    feedback: {
      notes: feedback.notes ?? {},
      ratings,
      helpfulRate: pct(n0(ratings.helpful), rated),
      rated,
      survey,
      answeredRate: pct(n0(survey.answered), n0(survey.total)),
      daily: tail(feedback.daily),
    },
    community: f.community ?? {},
    accounts: f.accounts ?? {},
  }
}

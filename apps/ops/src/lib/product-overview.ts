import { addDays, coreClock, deriveFeatures, kstDate, realSessions } from './v2'

const DAY = 24 * 60 * 60 * 1000
const DAILY_DAYS = 30

type Snapshot = Parameters<typeof coreClock>[0]

type ProductOverviewDay = {
  date: string
  coachingUsers: number | null
  coachingSessions: number | null
  readingUsers: number | null
  readingSessions: number | null
  challengeEntries: number | null
  challengeViews: number | null
}

export type ProductOverview = {
  clock: ReturnType<typeof coreClock>
  available: {
    coaching: boolean
    reading: boolean
    challenges: boolean
  }
  coaching: {
    users: number | null
    sessions: number | null
    completed: number | null
  }
  reading: {
    users: number | null
    sessions: number | null
    completed: number | null
  }
  challenges: {
    users: number | null
    entries: number | null
    viewers: number | null
    views: number | null
    active: number | null
  }
  daily: ProductOverviewDay[]
}

const finite = (value: unknown): number | null =>
  typeof value === 'number' && Number.isFinite(value) ? value : null

const record = (value: unknown): value is Record<string, any> =>
  value !== null && typeof value === 'object' && !Array.isArray(value)

function dailyByDate(value: unknown): Map<string, Record<string, any>> {
  const rows = Array.isArray(value) ? value : []
  const byDate = new Map<string, Record<string, any>>()
  for (const row of rows) {
    if (!record(row) || typeof row.date !== 'string') continue
    const date = row.date.slice(0, 10)
    if (/^\d{4}-\d{2}-\d{2}$/.test(date)) byDate.set(date, row)
  }
  return byDate
}

/**
 * 제품 개요용 고정 모델.
 * - 요약은 core 기준 시각의 직전 7일 `(asOf - 7일, asOf]`
 * - 일별은 KST 기준 asOfDay를 포함한 최근 30일
 * - 기능 일별 배열에 날짜가 없으면 0으로 채우지 않고 unknown(null)
 */
export function deriveProductOverview(snapshot: Snapshot): ProductOverview {
  const clock = coreClock(snapshot)
  const coreSection = snapshot.sections.core
  const core = coreSection?.data
  const coachingAvailable = coreSection?.ok === true && Array.isArray(core?.sessions)

  // deriveFeatures의 임의 tail 기준 대신 asOfDay로 직접 30일을 고르기 위해 전체 일별 행을 받는다.
  const featureModel = deriveFeatures(snapshot, Number.MAX_SAFE_INTEGER)
  const rawFeatures = coreSection?.ok === true && record(core?.features) ? core.features : null
  const readingAvailable = record(rawFeatures?.reading)
  const challengesAvailable = record(rawFeatures?.challenges)

  const sessions = coachingAvailable ? realSessions(snapshot) : []
  const rollingStart = clock.asOfMs - 7 * DAY
  const rollingActors = new Set<string>()
  let rollingSessions = 0

  for (const session of sessions) {
    const time = new Date(session.created_at).getTime()
    if (Number.isNaN(time) || time <= rollingStart || time > clock.asOfMs) continue
    rollingSessions += 1
    rollingActors.add(session.actor)
  }

  const firstDay = addDays(clock.asOfDay, -(DAILY_DAYS - 1))
  const coachingDaily = new Map<string, { actors: Set<string>; sessions: number }>()
  if (coachingAvailable) {
    for (let date = firstDay; date <= clock.asOfDay; date = addDays(date, 1)) {
      coachingDaily.set(date, { actors: new Set<string>(), sessions: 0 })
    }
    for (const session of sessions) {
      const time = new Date(session.created_at).getTime()
      if (Number.isNaN(time) || time > clock.asOfMs) continue
      const date = kstDate(session.created_at)
      const bucket = date ? coachingDaily.get(date) : undefined
      if (!bucket) continue
      bucket.sessions += 1
      bucket.actors.add(session.actor)
    }
  }

  const readingDaily = dailyByDate(featureModel?.reading.daily)
  const challengeDaily = dailyByDate(featureModel?.challenges.daily)
  const daily: ProductOverviewDay[] = []
  for (let date = firstDay; date <= clock.asOfDay; date = addDays(date, 1)) {
    const coaching = coachingDaily.get(date)
    const reading = readingDaily.get(date)
    const challenge = challengeDaily.get(date)
    daily.push({
      date,
      coachingUsers: coachingAvailable ? coaching?.actors.size ?? 0 : null,
      coachingSessions: coachingAvailable ? coaching?.sessions ?? 0 : null,
      readingUsers: readingAvailable && reading ? finite(reading.users) : null,
      readingSessions: readingAvailable && reading ? finite(reading.sessions) : null,
      challengeEntries: challengesAvailable && challenge ? finite(challenge.entries) : null,
      challengeViews: challengesAvailable && challenge ? finite(challenge.views) : null,
    })
  }

  return {
    clock,
    available: {
      coaching: coachingAvailable,
      reading: readingAvailable,
      challenges: challengesAvailable,
    },
    coaching: {
      users: coachingAvailable ? rollingActors.size : null,
      sessions: coachingAvailable ? rollingSessions : null,
      completed: null,
    },
    reading: {
      users: readingAvailable ? finite(featureModel?.reading.sessions.users_d7) : null,
      sessions: readingAvailable ? finite(featureModel?.reading.sessions.d7) : null,
      // 현재 completed는 누적값뿐이라 최근 7일 값처럼 노출하지 않는다.
      completed: null,
    },
    challenges: {
      users: challengesAvailable ? finite(featureModel?.challenges.entries.users_d7) : null,
      entries: challengesAvailable ? finite(featureModel?.challenges.entries.d7) : null,
      viewers: challengesAvailable ? finite(featureModel?.challenges.views.users_d7) : null,
      views: challengesAvailable ? finite(featureModel?.challenges.views.d7) : null,
      active: challengesAvailable ? finite(featureModel?.challenges.challenges.active) : null,
    },
    daily,
  }
}

import { DAY, kstDate } from './days'
import { coreClock, num, pct, realSessions, type SessionRow } from './snapshot'
import { biggestDrop, deriveFunnels, type FunnelStep } from './funnel'
import { coachOutcome } from './coaching'
import { deriveTrend, type Unit } from './trend'
import { deriveCohorts, nextWeekReturn, type PromptChange } from './cohorts'

type Snapshot = Parameters<typeof deriveTrend>[0]

export type UnifiedFeature = 'coaching' | 'reading' | 'challenge'

export type ActivityRow = {
  activity_id: string
  feature: UnifiedFeature
  created_at: string
  actor: string
  signup_at: string
  signup_d7?: boolean
  platform: '앱' | '웹'
  device: string
  status: string
  is_team: boolean
}

type ActorRow = {
  actor: string
  platform: string
  device: string
  signupDay: string | null
  isNew: boolean
  sessions: number
  lifetime: number
  lastAt: string
  last: {
    status: string
    coach: string
    turns: number | null
    coachSessionId: string | null
    practiceSessionId: string
  }
}

export type UnifiedActorRow = Omit<ActorRow, 'last'> & {
  featureCounts: Record<UnifiedFeature, number>
  last: ActorRow['last'] & {
    feature: UnifiedFeature
    featureLabel: string
    href: string
  }
}

export type UnifiedOverview = {
  available: boolean
  reason: string | null
  trend: ReturnType<typeof deriveTrend> | null
  cohorts: ReturnType<typeof deriveCohorts> | null
  nextWeek: ReturnType<typeof nextWeekReturn> | null
  actors: UnifiedActorRow[]
  funnels: {
    allApp: FunnelStep[]
    d7App: FunnelStep[]
    allWeb: FunnelStep[]
    d7Web: FunnelStep[]
    all: FunnelStep[]
    d7: FunnelStep[]
  }
  headline: string | null
}

const FEATURES: UnifiedFeature[] = ['coaching', 'reading', 'challenge']
const FEATURE_LABEL: Record<UnifiedFeature, string> = {
  coaching: '코칭',
  reading: '리딩',
  challenge: '챌린지',
}
const FEATURE_HREF: Record<Exclude<UnifiedFeature, 'coaching'>, string> = {
  reading: '/ops/reading',
  challenge: '/ops/challenges',
}
const READING_STATUS: Record<string, string> = {
  completed: '완료',
  stopped: '중단',
  in_progress: '진행 중',
  failed: '실패',
}
const CHALLENGE_STATUS: Record<string, string> = {
  visible: '공개',
  hidden: '숨김',
  hidden_by_report: '신고로 숨김',
  deleted: '삭제됨',
}
const EMPTY_FUNNELS: UnifiedOverview['funnels'] = {
  allApp: [],
  d7App: [],
  allWeb: [],
  d7Web: [],
  all: [],
  d7: [],
}

const record = (value: unknown): value is Record<string, any> =>
  value !== null && typeof value === 'object' && !Array.isArray(value)

const validTime = (value: unknown): value is string =>
  typeof value === 'string' && value.length > 0 && !Number.isNaN(new Date(value).getTime())

function parseActivity(value: unknown): ActivityRow | null {
  if (!record(value)) return null
  if (!FEATURES.includes(value.feature)) return null
  if (typeof value.activity_id !== 'string' || !value.activity_id.startsWith(`${value.feature}:`) || value.activity_id.length <= value.feature.length + 1) return null
  if (!validTime(value.created_at) || !validTime(value.signup_at)) return null
  if (value.signup_d7 !== undefined && typeof value.signup_d7 !== 'boolean') return null
  if (typeof value.actor !== 'string' || value.actor.trim() === '') return null
  if (value.platform !== '앱' && value.platform !== '웹') return null
  if (typeof value.device !== 'string' || typeof value.status !== 'string' || typeof value.is_team !== 'boolean') return null
  return {
    activity_id: value.activity_id,
    feature: value.feature,
    created_at: value.created_at,
    actor: value.actor,
    signup_at: value.signup_at,
    ...(typeof value.signup_d7 === 'boolean' ? { signup_d7: value.signup_d7 } : {}),
    platform: value.platform,
    device: value.device,
    status: value.status,
    is_team: value.is_team,
  }
}

function originalSessionMap(snapshot: Snapshot) {
  const core = snapshot.sections.core?.ok ? snapshot.sections.core.data : null
  const rows: SessionRow[] = Array.isArray(core?.sessions) ? core.sessions : []
  const map = new Map<string, SessionRow>()
  for (const row of rows) {
    if (!row || typeof row.practice_session_id !== 'string') continue
    map.set(row.practice_session_id, row)
    map.set(`coaching:${row.practice_session_id}`, row)
  }
  return map
}

function normalizeActivities(snapshot: Snapshot, rawRows: unknown[], asOfMs: number):
  | { activities: ActivityRow[]; sessions: SessionRow[]; error: null }
  | { activities: []; sessions: []; error: string } {
  const byId = new Map<string, ActivityRow>()
  for (let index = 0; index < rawRows.length; index++) {
    const raw = rawRows[index]
    // 팀 행, 이미 본 ID, as_of 뒤의 행은 지표에서 제외하는 정상적인 경우다.
    if (record(raw) && raw.is_team === true) continue
    if (record(raw) && typeof raw.activity_id === 'string' && byId.has(raw.activity_id)) continue
    if (record(raw) && validTime(raw.created_at) && new Date(raw.created_at).getTime() > asOfMs) continue

    const row = parseActivity(raw)
    if (!row) return { activities: [], sessions: [], error: `activity_rows[${index}] 형식이 잘못됐다` }
    byId.set(row.activity_id, row)
  }
  const activities = [...byId.values()].sort((a, b) => {
    const time = new Date(a.created_at).getTime() - new Date(b.created_at).getTime()
    return time || a.activity_id.localeCompare(b.activity_id)
  })
  const byActor = Map.groupBy(activities, (row) => row.actor)

  const originals = originalSessionMap(snapshot)
  const sessions: SessionRow[] = []
  for (const list of byActor.values()) {
    const total = list.length
    list.forEach((row, index) => {
      const original = row.feature === 'coaching' ? originals.get(row.activity_id) : undefined
      sessions.push({
        ...(original ?? {}),
        practice_session_id: row.activity_id,
        created_at: row.created_at,
        actor: row.actor,
        nth: index + 1,
        total,
        is_team: false,
        platform: row.platform,
        device: row.device,
        signup_at: row.signup_at,
        status: row.status,
      })
    })
  }
  sessions.sort((a, b) => a.created_at.localeCompare(b.created_at) || a.practice_session_id.localeCompare(b.practice_session_id))
  return { activities, sessions, error: null }
}

function syntheticSnapshot(snapshot: Snapshot, sessions: SessionRow[]): Snapshot {
  const coreSection = snapshot.sections.core!
  // deriveTrend의 사용량 값은 sessions에서만 계산된다.
  // daily_active는 가입(signups_real/signups_app_real) 분모용으로만 원본을 유지한다.
  return {
    ...snapshot,
    sections: {
      ...snapshot.sections,
      core: {
        ...coreSection,
        data: {
          ...(record(coreSection.data) ? coreSection.data : {}),
          sessions,
        },
      },
    },
  }
}

function signupUsers(steps: FunnelStep[]): number | null {
  const signup = steps.find((step) => step.step === '가입')
  return signup ? signup.users : null
}

function activityCounts(rows: ActivityRow[]) {
  const byActor = Map.groupBy(rows, (row) => row.actor)
  let used = 0
  let repeated = 0
  let returned = 0
  for (const list of byActor.values()) {
    used += 1
    if (list.length >= 2) repeated += 1
    if (new Set(list.map((row) => kstDate(row.created_at)).filter(Boolean)).size >= 2) returned += 1
  }
  return { used, repeated, returned }
}

function unifiedFunnel(signups: number | null, rows: ActivityRow[], label: string): { steps: FunnelStep[]; reason: string | null } {
  if (signups === null) return { steps: [], reason: null }
  const counts = activityCounts(rows)
  if (counts.used > signups) {
    return { steps: [], reason: `${label} 가입 ${signups}명보다 기능 이용 배우 ${counts.used}명이 많아 퍼널을 계산하지 않았다` }
  }
  const users = [signups, counts.used, counts.repeated, counts.returned]
  const definitions = [
    { step: '가입', label: '가입' },
    { step: '기능 이용', label: '기능 이용' },
    { step: '2번 이상 이용', label: '2번 이상 이용' },
    { step: '다른 날 재이용', label: '다른 날 재이용' },
  ]
  return {
    steps: definitions.map((definition, index) => ({
      ...definition,
      users: users[index],
      rate: index === 0 ? null : pct(users[index], users[index - 1]),
      fromTop: pct(users[index], users[0]),
    })),
    reason: null,
  }
}

function deriveUnifiedFunnels(
  snapshot: Snapshot,
  activities: ActivityRow[],
  asOfMs: number
): { funnels: UnifiedOverview['funnels']; reasons: string[] } {
  const original = deriveFunnels(snapshot)
  const latest = new Map<string, ActivityRow>()
  for (const row of activities) {
    const hit = latest.get(row.actor)
    if (!hit || new Date(row.created_at).getTime() > new Date(hit.created_at).getTime() || (row.created_at === hit.created_at && row.activity_id > hit.activity_id)) {
      latest.set(row.actor, row)
    }
  }
  const d7Start = asOfMs - 7 * DAY
  const boundaryHour = Math.floor(d7Start / (60 * 60 * 1000)) * 60 * 60 * 1000
  const hasPartialBoundaryHour = boundaryHour !== d7Start
  const scoped = (platform: '앱' | '웹' | null, d7: boolean) => {
    const candidates = [...latest.entries()].filter(([, row]) => platform === null || row.platform === platform)
    const uncertain = d7 && hasPartialBoundaryHour && candidates.some(([, row]) => row.signup_d7 === undefined && new Date(row.signup_at).getTime() === boundaryHour)
    if (uncertain) return { rows: [] as ActivityRow[], uncertain: true }
    const actors = new Set(
      candidates
        .filter(([, row]) => !d7 || (typeof row.signup_d7 === 'boolean' ? row.signup_d7 : new Date(row.signup_at).getTime() > d7Start && new Date(row.signup_at).getTime() <= asOfMs))
        .map(([actor]) => actor)
    )
    return { rows: activities.filter((row) => actors.has(row.actor)), uncertain: false }
  }
  const allApp = signupUsers(original.allApp)
  const d7App = signupUsers(original.d7App)
  const allWeb = signupUsers(original.allWeb)
  const d7Web = signupUsers(original.d7Web)
  const all = signupUsers(original.all) ?? (allApp !== null && allWeb !== null ? allApp + allWeb : null)
  const d7 = signupUsers(original.d7) ?? (d7App !== null && d7Web !== null ? d7App + d7Web : null)

  const build = (label: string, signups: number | null, scope: ReturnType<typeof scoped>) => {
    if (scope.uncertain && signups !== null) {
      return { steps: [] as FunnelStep[], reason: `${label} signup_at이 시간 단위라 최근 7일 경계의 가입자를 확정할 수 없어 퍼널을 계산하지 않았다` }
    }
    return unifiedFunnel(signups, scope.rows, label)
  }
  const built = {
    allApp: build('앱 전체', allApp, scoped('앱', false)),
    d7App: build('앱 최근 7일', d7App, scoped('앱', true)),
    allWeb: build('웹 전체', allWeb, scoped('웹', false)),
    d7Web: build('웹 최근 7일', d7Web, scoped('웹', true)),
    all: build('전체 기간', all, scoped(null, false)),
    d7: build('최근 7일', d7, scoped(null, true)),
  }
  return {
    funnels: {
      allApp: built.allApp.steps,
      d7App: built.d7App.steps,
      allWeb: built.allWeb.steps,
      d7Web: built.d7Web.steps,
      all: built.all.steps,
      d7: built.d7.steps,
    },
    reasons: [...new Set(Object.values(built).map((item) => item.reason).filter((reason): reason is string => reason !== null))],
  }
}

function featureCounts(activities: ActivityRow[], fromMs: number) {
  const counts = new Map<string, Record<UnifiedFeature, number>>()
  for (const row of activities) {
    if (new Date(row.created_at).getTime() < fromMs) continue
    const current = counts.get(row.actor) ?? { coaching: 0, reading: 0, challenge: 0 }
    current[row.feature] += 1
    counts.set(row.actor, current)
  }
  return counts
}

function displayStatus(feature: UnifiedFeature, status: string) {
  const key = status.toLowerCase()
  if (feature === 'reading') return READING_STATUS[key] ?? status
  if (feature === 'challenge') return CHALLENGE_STATUS[key] ?? status
  return status
}

function statusLevel(feature: UnifiedFeature, status: string): ActorRow['last']['coach'] {
  const key = status.toLowerCase()
  if (feature === 'challenge' && key === 'visible') return 'good'
  if (/fail|error|실패/i.test(status)) return 'bad'
  if (/complete|completed|done|ready|published|submitted|closed|완료/i.test(status)) return 'good'
  if (/stop|stopped|open|pending|in_progress|hidden|진행|중단|숨김/i.test(status)) return 'warn'
  return 'info'
}

export function deriveActors(snapshot: Snapshot, days = 7): ActorRow[] {
  const clock = coreClock(snapshot)
  const from = clock.asOfMs - days * DAY
  const rows = realSessions(snapshot).filter((row) => new Date(row.created_at).getTime() >= from)
  const byActor = Map.groupBy(rows, (row) => row.actor)
  const out: ActorRow[] = []
  for (const [actor, list] of byActor) {
    list.sort((a, b) => b.created_at.localeCompare(a.created_at))
    const last = list[0]
    const signupDay = kstDate(last.signup_at)
    out.push({
      actor,
      platform: last.platform,
      device: last.device,
      signupDay,
      isNew: signupDay !== null && new Date(last.signup_at).getTime() >= from,
      sessions: list.length,
      lifetime: Math.max(...list.map((row) => num(row.total) ?? 0)),
      lastAt: last.created_at,
      last: {
        status: coachOutcome(last).label,
        coach: coachOutcome(last).level,
        turns: num(last.turns_actor),
        coachSessionId: last.coach_session_id ?? null,
        practiceSessionId: last.practice_session_id,
      },
    })
  }
  return out.sort((a, b) => b.lastAt.localeCompare(a.lastAt))
}

function deriveUnifiedActors(snapshot: Snapshot, activities: ActivityRow[]): UnifiedActorRow[] {
  const rowsById = new Map(activities.map((row) => [row.activity_id, row]))
  const counts = featureCounts(activities, coreClock(snapshot).asOfMs - 7 * DAY)
  return deriveActors(snapshot).flatMap((actor) => {
    const activity = rowsById.get(actor.last.practiceSessionId)
    if (!activity) return []
    const coachingHref = actor.last.coachSessionId
      ? `/ops/sessions?session=${encodeURIComponent(actor.last.coachSessionId)}`
      : `/ops/langfuse/${encodeURIComponent(activity.activity_id.replace(/^coaching:/, ''))}`
    return [{
      ...actor,
      featureCounts: counts.get(actor.actor) ?? { coaching: 0, reading: 0, challenge: 0 },
      last: {
        ...actor.last,
        status: activity.feature === 'coaching' ? actor.last.status : displayStatus(activity.feature, activity.status),
        coach: activity.feature === 'coaching' ? actor.last.coach : statusLevel(activity.feature, activity.status),
        feature: activity.feature,
        featureLabel: FEATURE_LABEL[activity.feature],
        href: activity.feature === 'coaching' ? coachingHref : FEATURE_HREF[activity.feature],
      },
    }]
  })
}

function headlineFor(funnels: UnifiedOverview['funnels'], actors: UnifiedActorRow[]) {
  const drop = biggestDrop(funnels.d7)
  if (drop && drop.from.users > 0) {
    return `최근 7일 ${drop.from.label} ${drop.from.users}명 중 ${drop.to.users}명(${pct(drop.to.users, drop.from.users)}%)만 ${drop.to.label}까지 갔다`
  }
  if (actors.length === 0) return '최근 7일 코칭·리딩·챌린지를 이용한 배우가 없다'
  return null
}

function unavailable(reason: string): UnifiedOverview {
  return {
    available: false,
    reason,
    trend: null,
    cohorts: null,
    nextWeek: null,
    actors: [],
    funnels: { ...EMPTY_FUNNELS },
    headline: null,
  }
}

/**
 * 개요의 기존 모양을 유지하면서 코칭·리딩·챌린지 활동을 한 사람/세션으로 합친다.
 * activity_rows가 없으면 코칭 전용 sessions로 대체하지 않고 모든 통합 지표를 unknown(null)로 둔다.
 */
export function deriveUnifiedOverview(
  snapshot: Snapshot,
  unit: Unit,
  promptChanges: PromptChange[] = []
): UnifiedOverview {
  const coreSection = snapshot.sections.core
  const core = coreSection?.ok === true && record(coreSection.data) ? coreSection.data : null
  if (!core || !Array.isArray(core.activity_rows)) {
    return unavailable(coreSection?.ok === true ? '운영 API가 activity_rows를 주지 않았다' : '운영 DB 데이터를 읽지 못했다')
  }

  const clock = coreClock(snapshot)
  if (!Number.isFinite(clock.asOfMs)) return unavailable('운영 DB 기준 시각을 읽지 못했다')

  const normalized = normalizeActivities(snapshot, core.activity_rows, clock.asOfMs)
  if (normalized.error) return unavailable(normalized.error)
  const { activities, sessions } = normalized
  const unified = syntheticSnapshot(snapshot, sessions)
  const trend = deriveTrend(unified, unit)
  const cohorts = deriveCohorts(unified, 'first', promptChanges)
  const actors = deriveUnifiedActors(unified, activities)
  const funnelResult = deriveUnifiedFunnels(snapshot, activities, clock.asOfMs)

  return {
    available: true,
    reason: funnelResult.reasons.length ? funnelResult.reasons.join(' · ') : null,
    trend,
    cohorts,
    nextWeek: nextWeekReturn(cohorts),
    actors,
    funnels: funnelResult.funnels,
    headline: headlineFor(funnelResult.funnels, actors),
  }
}

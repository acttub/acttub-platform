/** 개요: 코칭·리딩·챌린지 이용을 한 사람으로 합친 추이, 이번 주 배우, 가입부터 재이용까지의 퍼널. */
import { z } from 'astro/zod'
import { coachOutcome } from './coaching'
import { deriveRetention } from './cohorts'
import { DAY, kstDate } from './days'
import { biggestDrop, deriveFunnels, toSteps, type FunnelStep } from './funnel'
import { at, list } from './rows'
import { time } from './schema'
import { coreClock, dataOf, num, type Level, type SessionRow, type SnapshotLike } from './snapshot'
import { deriveTrend, type Unit } from './trend'

const HOUR = 60 * 60 * 1000
const FEATURE = {
  coaching: { label: '코칭', href: '' },
  reading: { label: '리딩', href: '/ops/reading' },
  challenge: { label: '챌린지', href: '/ops/challenges' },
}
/** 리딩과 챌린지의 상태를 부르는 말과 표시 색. */
const STATUS: Record<string, { label: string; level: Level }> = {
  completed: { label: '완료', level: 'good' },
  stopped: { label: '중단', level: 'warn' },
  in_progress: { label: '진행 중', level: 'warn' },
  failed: { label: '실패', level: 'bad' },
  visible: { label: '공개', level: 'good' },
  hidden: { label: '숨김', level: 'warn' },
  hidden_by_report: { label: '신고로 숨김', level: 'warn' },
  deleted: { label: '삭제됨', level: 'info' },
}
const FUNNEL_STEPS = ['가입', '기능 이용', '2번 이상 이용', '다른 날 재이용']
const SCOPES = [
  { key: 'allApp', label: '앱 전체', platform: '앱', recent: false },
  { key: 'd7App', label: '앱 최근 7일', platform: '앱', recent: true },
  { key: 'allWeb', label: '웹 전체', platform: '웹', recent: false },
  { key: 'd7Web', label: '웹 최근 7일', platform: '웹', recent: true },
  { key: 'all', label: '전체 기간', platform: null, recent: false },
  { key: 'd7', label: '최근 7일', platform: null, recent: true },
] as const
type Scope = (typeof SCOPES)[number]
const byScope = (steps: (scope: Scope) => FunnelStep[]) =>
  Object.fromEntries(SCOPES.map((scope) => [scope.key, steps(scope)])) as Record<Scope['key'], FunnelStep[]>

const activity = z.object({
  activity_id: z.string(),
  feature: z.enum(['coaching', 'reading', 'challenge']),
  created_at: time,
  actor: z.string().regex(/\S/),
  signup_at: time,
  signup_d7: z.boolean().optional(),
  platform: z.enum(['앱', '웹']),
  device: z.string(),
  status: z.string(),
  is_team: z.literal(false),
}).refine((row) => row.activity_id.startsWith(`${row.feature}:`) && row.activity_id.length > row.feature.length + 1)
export type ActivityRow = z.infer<typeof activity>

/** 이용 기록을 최근 것부터. 모양이 틀린 줄이 하나라도 있으면 틀린 숫자를 보이지 않게 던진다. */
function readActivities(raw: any[], asOfMs: number): ActivityRow[] {
  const rows = new Map<string, ActivityRow>()
  raw.forEach((row, index) => {
    // 팀 행, 이미 본 ID, as_of 뒤의 행은 지표에서 제외하는 정상적인 경우다.
    if (row?.is_team === true || rows.has(row?.activity_id) || at(row?.created_at) > asOfMs) return
    const parsed = activity.safeParse(row)
    if (!parsed.success) throw new Error(`activity_rows[${index}] 형식이 잘못됐다`)
    rows.set(parsed.data.activity_id, parsed.data)
  })
  return [...rows.values()].sort((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at))
}

/** 최근 7일 이용한 배우. 마지막 이용이 최근인 사람부터다. */
function recentActors(rows: ActivityRow[], sessions: Map<string, SessionRow>, from: number) {
  const lifetime = Map.groupBy(rows, (row) => row.actor)
  const recent = Map.groupBy(rows.filter((row) => Date.parse(row.created_at) >= from), (row) => row.actor)
  return [...recent].map(([actor, own]) => {
    const [last] = own
    const { feature } = last
    // 코칭의 결과와 턴은 원본 세션에 있다. 다른 기능에는 원본 세션이 없다.
    const session = { ...sessions.get(last.activity_id), status: last.status } as SessionRow
    const coachSessionId = session.coach_session_id ?? null
    const outcome = feature === 'coaching' ? coachOutcome(session) : STATUS[last.status] ?? { label: last.status, level: 'info' }
    const count = (name: keyof typeof FEATURE) => own.filter((row) => row.feature === name).length
    return {
      actor,
      platform: last.platform,
      device: last.device,
      signupDay: kstDate(last.signup_at),
      isNew: Date.parse(last.signup_at) >= from,
      sessions: own.length,
      lifetime: lifetime.get(actor)!.length,
      lastAt: last.created_at,
      featureCounts: { coaching: count('coaching'), reading: count('reading'), challenge: count('challenge') },
      last: {
        status: outcome.label,
        coach: outcome.level,
        turns: num(session.turns_actor),
        feature,
        featureLabel: FEATURE[feature].label,
        links: feature === 'coaching'
          ? [
              ...(coachSessionId ? [{ text: '대화', href: `/ops/sessions?session=${encodeURIComponent(coachSessionId)}` }] : []),
              { text: '원문', href: `/ops/langfuse/${encodeURIComponent(last.activity_id.replace(/^coaching:/, ''))}` },
            ]
          : [{ text: '자세히', href: FEATURE[feature].href }],
      },
    }
  })
}

/** 가입 수는 원본 퍼널의 것을 쓰고, 그다음 단계는 이용 기록에서 센다. 셀 수 없는 범위는 비우고 까닭을 남긴다. */
function unifiedFunnels(snapshot: SnapshotLike, rows: ActivityRow[], asOfMs: number) {
  const recentFrom = asOfMs - 7 * DAY
  const boundaryHour = Math.floor(recentFrom / HOUR) * HOUR
  const people = Map.groupBy(rows, (row) => row.actor).values().map((own) => {
    const signup = Date.parse(own[0].signup_at)
    // 가입 시각은 시간 단위로 잘려 온다. 서버가 따로 알려 주지 않으면 경계가 낀 시간에 가입한 사람은 최근 7일인지 모른다.
    const unsure = signup === boundaryHour && boundaryHour !== recentFrom
    return {
      platform: own[0].platform,
      recent: own[0].signup_d7 ?? (unsure ? null : signup > recentFrom),
      repeated: own.length > 1,
      returned: new Set(own.map((row) => kstDate(row.created_at))).size > 1,
    }
  }).toArray()
  const original = deriveFunnels(snapshot)
  const signupsIn = (key: Scope['key']): number | null => original[key].find((step) => step.step === '가입')?.users ?? null
  const both = (app: number | null, web: number | null) => (app === null || web === null ? null : app + web)
  const reasons: string[] = []
  const funnels = byScope(({ key, label, platform, recent }) => {
    const signups = signupsIn(key) ?? (platform ? null : both(signupsIn(recent ? 'd7App' : 'allApp'), signupsIn(recent ? 'd7Web' : 'allWeb')))
    if (signups === null) return []
    const own = people.filter((person) => (!platform || person.platform === platform) && !(recent && person.recent === false))
    if (recent && own.some((person) => person.recent === null)) {
      reasons.push(`${label} signup_at이 시간 단위라 최근 7일 경계의 가입자를 확정할 수 없어 퍼널을 계산하지 않았다`)
      return []
    }
    if (own.length > signups) {
      reasons.push(`${label} 가입 ${signups}명보다 기능 이용 배우 ${own.length}명이 많아 퍼널을 계산하지 않았다`)
      return []
    }
    const users = [signups, own.length, own.filter((person) => person.repeated).length, own.filter((person) => person.returned).length]
    return toSteps(FUNNEL_STEPS.map((step, index) => ({ step, label: step, users: users[index] })))
  })
  return { funnels, reason: reasons.join(' · ') || null }
}

/**
 * 코칭·리딩·챌린지 활동을 한 사람/세션으로 합친다.
 * activity_rows가 없으면 코칭 전용 sessions로 대체하지 않고 모든 통합 지표를 unknown(null)로 둔다.
 */
export function deriveUnifiedOverview(snapshot: SnapshotLike, unit: Unit) {
  const core = dataOf(snapshot, 'core')
  const { asOfMs } = coreClock(snapshot)
  try {
    if (!core) throw new Error('운영 DB 데이터를 읽지 못했다')
    if (!Array.isArray(core.activity_rows)) throw new Error('운영 API가 activity_rows를 주지 않았다')
    if (Number.isNaN(asOfMs)) throw new Error('운영 DB 기준 시각을 읽지 못했다')
    const rows = readActivities(core.activity_rows, asOfMs)
    const sessions = new Map(list(core.sessions).map((row) => [`coaching:${row.practice_session_id}`, row as SessionRow]))
    const cohorts = deriveRetention(snapshot, 'week', 28, [], 'total')
    const actors = recentActors(rows, sessions, asOfMs - 7 * DAY)
    const { funnels, reason } = unifiedFunnels(snapshot, rows, asOfMs)
    const drop = biggestDrop(funnels.d7)
    return {
      available: true,
      reason,
      trend: deriveTrend(snapshot, unit, rows),
      cohorts,
      nextWeek: cohorts.status === 'ready' ? cohorts.next : { count: 0, base: 0, pct: null },
      actors,
      funnels,
      headline: drop ? `최근 7일 ${drop.from.label} ${drop.from.users}명 중 ${drop.to.users}명(${drop.to.rate}%)만 ${drop.to.label}까지 갔다`
        : actors.length ? null : '최근 7일 코칭·리딩·챌린지를 이용한 배우가 없다',
    }
  } catch (error) {
    return {
      available: false, reason: (error as Error).message, trend: null, cohorts: null, nextWeek: null,
      actors: [] as ReturnType<typeof recentActors>, funnels: byScope(() => []), headline: null,
    }
  }
}

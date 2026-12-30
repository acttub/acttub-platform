/** 묶어서 보기 (지표 × 단위 × 기준). */
import { addDays, DAY, kstDate, md } from './days'
import { CHART_COLORS } from './chart-colors'
import { coreClock, dataOf, num, pct, realSessions, type SessionRow, type SnapshotLike } from './snapshot'
import { coachOutcome } from './coaching'

export type GroupBy = 'none' | 'platform' | 'device' | 'stage' | 'blockage' | 'outcome'
export type GroupMetric = 'actors' | 'sessions' | 'signups'
export type GroupUnit = 'week' | 'day'
export type GroupPlatform = 'all' | '앱' | '웹'

export const GROUP_BY_LABEL: Record<GroupBy, string> = {
  none: '묶지 않음',
  platform: '앱 / 웹',
  device: '기기',
  stage: '처음 / 다시',
  blockage: '막힘 종류',
  outcome: '대화 결과',
}
export const GROUP_METRIC_LABEL: Record<GroupMetric, string> = {
  actors: '코칭한 배우',
  sessions: '코칭 세션',
  signups: '가입',
}

const OUTCOME_COLOR: Record<string, string> = {
  마무리: CHART_COLORS.good,
  '코치가 마무리': '#22c55e',
  '대화 중 멈춤': CHART_COLORS.warn,
  '배우가 끝냄': CHART_COLORS.app,
  '턴 한도로 끝': '#a78bfa',
  '대화 안 시작': '#fb923c',
  '분석 실패': CHART_COLORS.bad,
}
const NAMED_COLOR: Record<string, string> = {
  앱: CHART_COLORS.app,
  웹: CHART_COLORS.web,
  '처음 온 배우': CHART_COLORS.main,
  '돌아온 배우': CHART_COLORS.good,
  '첫 코칭': CHART_COLORS.main,
  '다시 코칭': CHART_COLORS.good,
  전체: CHART_COLORS.main,
  기타: CHART_COLORS.gray,
  ...OUTCOME_COLOR,
}
const PALETTE = ['#d6ff3e', '#7aa2ff', '#49c7d3', '#4ade80', '#fbbf24', '#f87171', '#a78bfa', '#fb923c']

export function parseGroupParams(params: URLSearchParams, defaults: Partial<{ metric: GroupMetric; unit: GroupUnit; by: GroupBy; platform: GroupPlatform }> = {}) {
  const pick = <T extends string>(value: string | null, allowed: readonly T[], fallback: T): T =>
    value !== null && (allowed as readonly string[]).includes(value) ? (value as T) : fallback
  const metric = pick(params.get('g_metric'), ['actors', 'sessions', 'signups'] as const, defaults.metric ?? 'actors')
  const unit = pick(params.get('g_unit'), ['week', 'day'] as const, defaults.unit ?? 'week')
  let by = pick(params.get('g_by'), ['none', 'platform', 'device', 'stage', 'blockage', 'outcome'] as const, defaults.by ?? 'platform')
  const platform = pick(params.get('g_plat'), ['all', '앱', '웹'] as const, defaults.platform ?? 'all')
  // 가입은 일별 앱/웹 합계만 있다 — 다른 기준으로는 못 묶는다.
  if (metric === 'signups' && by !== 'none' && by !== 'platform') by = 'platform'
  return { metric, unit, by, platform }
}

type Bucket = { label: string; from: number; to: number; days: string[] }

function buckets(clock: ReturnType<typeof coreClock>, unit: GroupUnit): Bucket[] {
  const out: Bucket[] = []
  if (unit === 'week') {
    for (let w = 9; w >= 0; w--) {
      const to = clock.asOfMs - 7 * w * DAY
      const from = to - 7 * DAY
      const firstDay = kstDate(from)!
      const days = Array.from({ length: 7 }, (_, i) => addDays(firstDay, i))
      out.push({ label: md(firstDay), from, to, days })
    }
  } else {
    for (let i = 41; i >= 0; i--) {
      const day = addDays(clock.basisDay, -i)
      const from = new Date(`${day}T00:00:00+09:00`).getTime()
      out.push({ label: md(day), from: from - 1, to: from + DAY - 1, days: [day] })
    }
  }
  return out
}

export function deriveGrouped(snapshot: SnapshotLike, options: ReturnType<typeof parseGroupParams>) {
  const { metric, unit, by, platform } = options
  const clock = coreClock(snapshot)
  const list = buckets(clock, unit)
  const labels = list.map((bucket) => bucket.label)
  const counts = new Map<string, number[]>()
  const add = (group: string, index: number, value = 1) => {
    if (!counts.has(group)) counts.set(group, labels.map(() => 0))
    counts.get(group)![index] += value
  }
  let note = ''

  if (metric === 'signups') {
    const core = dataOf(snapshot, 'core')
    const daily = new Map<string, any>()
    for (const row of Array.isArray(core?.daily_active) ? core.daily_active : []) daily.set(row.date, row)
    const firstCovered = [...daily.keys()].sort()[0] ?? null
    list.forEach((bucket, index) => {
      for (const day of bucket.days) {
        const row = daily.get(day)
        if (!row) continue
        const total = num(row.signups_real) ?? 0
        const app = num(row.signups_app_real) ?? 0
        const web = Math.max(0, total - app)
        if (by === 'platform') {
          if (platform !== '웹') add('앱', index, app)
          if (platform !== '앱') add('웹', index, web)
        } else {
          add('전체', index, platform === '앱' ? app : platform === '웹' ? web : total)
        }
      }
    })
    note = `가입은 운영 DB 일별 합계(${firstCovered ? md(firstCovered) : '—'}부터)라 앱/웹으로만 나눌 수 있다.`
  } else {
    const rows = realSessions(snapshot).filter((row) => platform === 'all' || row.platform === platform)
    const firstSeen = new Map<string, number>()
    for (const row of realSessions(snapshot)) {
      const time = new Date(row.created_at).getTime()
      if (!firstSeen.has(row.actor) || time < firstSeen.get(row.actor)!) firstSeen.set(row.actor, time)
    }
    const groupOf = (row: SessionRow, bucket: Bucket): string => {
      switch (by) {
        case 'platform': return row.platform || '—'
        case 'device': return row.device || '—'
        case 'blockage': return row.blockage_kind ?? '—'
        case 'outcome': return coachOutcome(row).label
        case 'stage':
          return metric === 'actors'
            ? (firstSeen.get(row.actor) ?? 0) > bucket.from ? '처음 온 배우' : '돌아온 배우'
            : row.nth === 1 ? '첫 코칭' : '다시 코칭'
        default: return '전체'
      }
    }
    list.forEach((bucket, index) => {
      const inBucket = rows
        .filter((row) => {
          const time = new Date(row.created_at).getTime()
          return time > bucket.from && time <= bucket.to
        })
        .sort((a, b) => a.created_at.localeCompare(b.created_at))
      if (metric === 'sessions') {
        for (const row of inBucket) add(groupOf(row, bucket), index)
      } else {
        // 사람은 한 칸에 한 번만 센다 — 그 기간 마지막 세션의 기준으로.
        const last = new Map<string, SessionRow>()
        for (const row of inBucket) last.set(row.actor, row)
        for (const row of last.values()) add(groupOf(row, bucket), index)
      }
    })
    if (metric === 'actors' && by !== 'none' && by !== 'stage') note = '한 사람은 한 칸에 한 번만 센다 — 그 기간 마지막 세션 기준.'
    if (by === 'stage') note = metric === 'actors' ? '처음 온 배우 = 그 기간에 첫 코칭을 한 사람.' : '첫 코칭 = 그 배우의 첫 번째 코칭 세션.'
  }

  // 큰 묶음부터, 여섯 번째부터는 기타로 합친다.
  let groups = [...counts.entries()]
    .map(([name, values]) => ({ name, values, total: values.reduce((a, b) => a + b, 0) }))
    .sort((a, b) => b.total - a.total)
  if (groups.length > 6) {
    const rest = groups.slice(5)
    groups = [
      ...groups.slice(0, 5),
      { name: '기타', values: labels.map((_, i) => rest.reduce((sum, g) => sum + g.values[i], 0)), total: rest.reduce((sum, g) => sum + g.total, 0) },
    ]
  }
  const grand = groups.reduce((sum, g) => sum + g.total, 0)
  const colored = groups.map((group, index) => ({
    ...group,
    color: NAMED_COLOR[group.name] ?? PALETTE[index % PALETTE.length],
    share: pct(group.total, grand),
    recent: group.values.at(-1) ?? 0,
    previous: group.values.at(-2) ?? 0,
  }))
  return { labels, groups: colored, grand, note, unit, metric, by, platform }
}

/** 묶어서 보기 (지표 × 단위 × 기준). 고를 수 있는 값은 아래 이름표가 전부다. 화면의 단추도 이것으로 그린다. */
import { CHART_COLORS as C } from './chart-colors'
import { coachOutcome } from './coaching'
import { md } from './days'
import { pick } from './format'
import { sum } from './rows'
import { pct, type SessionRow, type SnapshotLike } from './snapshot'
import { sessionCells, signupsOf } from './trend'

export const GROUP_METRIC = { actors: '코칭한 배우', sessions: '코칭 세션', signups: '가입' }
export const GROUP_UNIT = { week: '주 · 10주', day: '일 · 42일' }
export const GROUP_BY = { none: '묶지 않음', platform: '앱 / 웹', device: '기기', stage: '처음 / 다시', blockage: '막힘 종류', outcome: '대화 결과' }
export const GROUP_PLATFORM = { all: '전체', 앱: '앱만', 웹: '웹만' }
export type GroupOptions = {
  metric: keyof typeof GROUP_METRIC
  unit: keyof typeof GROUP_UNIT
  by: keyof typeof GROUP_BY
  platform: keyof typeof GROUP_PLATFORM
}

const COLOR: Record<string, string> = {
  앱: C.app,
  웹: C.web,
  '처음 온 배우': C.main,
  '돌아온 배우': C.good,
  '첫 코칭': C.main,
  '다시 코칭': C.good,
  전체: C.main,
  기타: C.gray,
  마무리: C.good,
  '코치가 마무리': '#22c55e',
  '대화 중 멈춤': C.warn,
  '배우가 끝냄': C.app,
  '턴 한도로 끝': '#a78bfa',
  '대화 안 시작': '#fb923c',
  '분석 실패': C.bad,
}
const PALETTE = ['#d6ff3e', '#7aa2ff', '#49c7d3', '#4ade80', '#fbbf24', '#f87171']

/** 가입은 일별 앱/웹 합계만 있다 — 다른 기준으로는 못 묶는다. */
export const canGroup = (metric: GroupOptions['metric'], by: string): boolean => metric !== 'signups' || by === 'none' || by === 'platform'

export function parseGroupParams(params: URLSearchParams, defaults: Partial<GroupOptions> = {}): GroupOptions {
  const metric = pick(params, 'g_metric', GROUP_METRIC, defaults.metric ?? 'actors')
  const by = pick(params, 'g_by', GROUP_BY, defaults.by ?? 'platform')
  return {
    metric,
    unit: pick(params, 'g_unit', GROUP_UNIT, defaults.unit ?? 'week'),
    by: canGroup(metric, by) ? by : 'platform',
    platform: pick(params, 'g_plat', GROUP_PLATFORM, defaults.platform ?? 'all'),
  }
}

export function deriveGrouped(snapshot: SnapshotLike, { metric, unit, by, platform }: GroupOptions) {
  const cells = sessionCells(snapshot, unit, unit === 'week' ? 10 : 42)
  const signups = signupsOf(snapshot)
  const groupOf = (row: SessionRow, isNew: (actor: string) => boolean): string => {
    switch (by) {
      case 'platform': return row.platform || '—'
      case 'device': return row.device || '—'
      case 'blockage': return row.blockage_kind ?? '—'
      case 'outcome': return coachOutcome(row).label
      case 'stage':
        if (metric === 'actors') return isNew(row.actor) ? '처음 온 배우' : '돌아온 배우'
        return row.nth === 1 ? '첫 코칭' : '다시 코칭'
      default: return '전체'
    }
  }
  /** 한 칸에서 묶음마다 센 수. 같은 묶음이 여러 번 나오면 더한다. */
  const countsIn = ({ from, to, rows, isNew }: (typeof cells)[number]): [group: string, count: number][] => {
    if (metric === 'signups') {
      const { signupsApp, signupsWeb } = signups.between(from, to)
      const parts = [['앱', signupsApp], ['웹', signupsWeb]] as [string, number][]
      return parts.filter(([name]) => platform === 'all' || platform === name).map(([name, count]) => [by === 'platform' ? name : '전체', count])
    }
    const own = rows.filter((row) => platform === 'all' || row.platform === platform).sort((a, b) => Date.parse(a.created_at) - Date.parse(b.created_at))
    // 사람은 한 칸에 한 번만 센다 — 그 기간 마지막 세션의 기준으로.
    const counted = metric === 'actors' ? new Map(own.map((row) => [row.actor, row])).values() : own
    return [...counted].map((row) => [groupOf(row, isNew), 1])
  }
  const values = new Map<string, number[]>()
  cells.forEach((cell, index) => {
    for (const [group, count] of countsIn(cell)) {
      if (!values.has(group)) values.set(group, cells.map(() => 0))
      values.get(group)![index] += count
    }
  })

  // 큰 묶음부터, 여섯 번째부터는 기타로 합친다.
  const groups = [...values].map(([name, counts]) => ({ name, values: counts, total: sum(counts) })).sort((a, b) => b.total - a.total)
  const rest = groups.length > 6 ? groups.splice(5) : []
  if (rest.length) groups.push({ name: '기타', values: cells.map((_, i) => sum(rest.map((group) => group.values[i]))), total: sum(rest.map((group) => group.total)) })
  const grand = sum(groups.map((group) => group.total))
  const note =
    metric === 'signups' ? `가입은 운영 DB 일별 합계(${md(signups.since)}부터)라 앱/웹으로만 나눌 수 있다.`
    : by === 'stage' ? (metric === 'actors' ? '처음 온 배우 = 그 기간에 첫 코칭을 한 사람.' : '첫 코칭 = 그 배우의 첫 번째 코칭 세션.')
    : metric === 'actors' && by !== 'none' ? '한 사람은 한 칸에 한 번만 센다 — 그 기간 마지막 세션 기준.'
    : ''
  return {
    labels: cells.map((cell) => md(cell.from)),
    groups: groups.map((group, index) => ({
      ...group,
      color: COLOR[group.name] ?? PALETTE[index],
      share: pct(group.total, grand),
      recent: group.values.at(-1)!,
      previous: group.values.at(-2)!,
    })),
    grand,
    note,
  }
}

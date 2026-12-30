/** 사용자 흐름 (7일 코호트 · 운영 DB). */
import { dataOf, num, pct, type SnapshotLike } from './snapshot'

const FUNNEL_STEPS = ['가입', '업로드 확정', '연습 세션', '분석 완료', '코치 대화', '대화 마무리'] as const
const STEP_LABEL: Record<string, string> = {
  가입: '가입',
  '업로드 확정': '영상 업로드',
  '연습 세션': '코칭 세션',
  '분석 완료': '분석 완료',
  '코치 대화': '코치 대화',
  '대화 마무리': '대화 마무리',
}

export type FunnelStep = { step: string; label: string; users: number; rate: number | null; fromTop: number | null }

export function funnelFrom(rows: any[] | undefined | null): FunnelStep[] {
  if (!Array.isArray(rows)) return []
  const byStep = new Map<string, number>()
  for (const row of rows) {
    const users = num(row?.users_real) ?? num(row?.users)
    if (typeof row?.step === 'string' && users !== null) byStep.set(row.step, users)
  }
  const steps: FunnelStep[] = []
  let top: number | null = null
  let prev: number | null = null
  for (const step of FUNNEL_STEPS) {
    const users = byStep.get(step)
    if (users === undefined) continue
    if (top === null) top = users
    steps.push({ step, label: STEP_LABEL[step] ?? step, users, rate: prev === null ? null : pct(users, prev), fromTop: pct(users, top) })
    prev = users
  }
  return steps
}

/** 가장 많이 잃는 단계 — 절대 인원 손실이 가장 큰 곳. */
export function biggestDrop(steps: FunnelStep[]) {
  let worst: { from: FunnelStep; to: FunnelStep; lost: number } | null = null
  for (let i = 1; i < steps.length; i++) {
    const lost = steps[i - 1].users - steps[i].users
    if (lost > 0 && (!worst || lost > worst.lost)) worst = { from: steps[i - 1], to: steps[i], lost }
  }
  return worst
}

export function deriveFunnels(snapshot: SnapshotLike) {
  const core = dataOf(snapshot, 'core')
  const byPlatform = core?.funnels_by_platform ?? {}
  const d7 = funnelFrom(core?.funnels?.d7)
  const all = funnelFrom(core?.funnels?.all)
  return {
    d7,
    all,
    d7App: funnelFrom(byPlatform?.d7?.['앱']),
    d7Web: funnelFrom(byPlatform?.d7?.['웹']),
    allApp: funnelFrom(byPlatform?.all?.['앱']),
    allWeb: funnelFrom(byPlatform?.all?.['웹']),
    drop: biggestDrop(d7),
    dropAll: biggestDrop(all),
  }
}

/** 사용자 흐름 (7일 코호트 · 운영 DB). */
import { list } from './rows'
import { dataOf, num, pct, type SnapshotLike } from './snapshot'

/** 단계 이름과 화면에 쓰는 이름. 적힌 순서가 단계 순서다. */
const STEP_LABEL = {
  가입: '가입',
  '업로드 확정': '영상 업로드',
  '연습 세션': '코칭 세션',
  '분석 완료': '분석 완료',
  '코치 대화': '코치 대화',
  '대화 마무리': '대화 마무리',
}

export type FunnelStep = { step: string; label: string; users: number; rate: number | null; fromTop: number | null }

/** 단계마다 앞 단계와 첫 단계에서 남은 비율을 붙인다. */
export const toSteps = (counts: Pick<FunnelStep, 'step' | 'label' | 'users'>[]): FunnelStep[] =>
  counts.map((count, index) => ({
    ...count,
    rate: index ? pct(count.users, counts[index - 1].users) : null,
    fromTop: pct(count.users, counts[0].users),
  }))

export function funnelFrom(rows: unknown): FunnelStep[] {
  const counts = new Map(list(rows).map((row) => [row.step, num(row.users_real) ?? num(row.users)]))
  return toSteps(Object.entries(STEP_LABEL).flatMap(([step, label]) => {
    const users = counts.get(step) ?? null
    return users === null ? [] : [{ step, label, users }]
  }))
}

/** 가장 많이 잃는 단계 — 절대 인원 손실이 가장 큰 곳. */
export function biggestDrop(steps: FunnelStep[]) {
  const [worst] = steps.slice(1)
    .map((to, index) => ({ from: steps[index], to, lost: steps[index].users - to.users }))
    .sort((a, b) => b.lost - a.lost)
  return worst?.lost > 0 ? worst : null
}

export function deriveFunnels(snapshot: SnapshotLike) {
  const core = dataOf(snapshot, 'core')
  const { all, d7 } = core?.funnels_by_platform ?? {}
  return {
    d7: funnelFrom(core?.funnels?.d7),
    all: funnelFrom(core?.funnels?.all),
    d7App: funnelFrom(d7?.앱),
    d7Web: funnelFrom(d7?.웹),
    allApp: funnelFrom(all?.앱),
    allWeb: funnelFrom(all?.웹),
  }
}

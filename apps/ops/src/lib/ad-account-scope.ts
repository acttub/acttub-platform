export const OBSERVED_ACTIVE_INSTAGRAM_ACCOUNT = {
  id: 'act_1030642832707168',
  label: '리뉴얼·대본 연습 광고',
  observedAt: '2026-09-27',
} as const

export type AdAccountScope = {
  state: 'matched' | 'mismatched' | 'unknown'
  sourceAccountId: string | null
  sourceLabel: string
  warning: string | null
}

function normalizeAccountId(value: unknown): string | null {
  if (typeof value !== 'string') return null
  const trimmed = value.trim()
  if (!trimmed) return null
  return trimmed.startsWith('act_') ? trimmed : `act_${trimmed}`
}

export function describeAdAccountScope(sourceAccountId: unknown): AdAccountScope {
  const source = normalizeAccountId(sourceAccountId)
  const active = OBSERVED_ACTIVE_INSTAGRAM_ACCOUNT

  if (!source) {
    return {
      state: 'unknown',
      sourceAccountId: null,
      sourceLabel: '수집 계정 ID 미확인',
      warning: '광고 수집 계정 ID를 확인할 수 없어 이 값이 현재 광고 전체인지 판단할 수 없다. 0원·설치값을 현재 광고 성과로 해석하지 않는다.',
    }
  }

  if (source === active.id) {
    return {
      state: 'matched',
      sourceAccountId: source,
      sourceLabel: `수집 계정 ${source}`,
      warning: null,
    }
  }

  return {
    state: 'mismatched',
    sourceAccountId: source,
    sourceLabel: `수집 계정 ${source}`,
    warning: `${active.observedAt} 확인: ${active.label} 계정 ${active.id}은 자동 수집 미연결. 이 화면의 지출·설치값은 연결된 다른 계정 ${source}의 데이터이며 현재 광고 성과가 아니다.`,
  }
}

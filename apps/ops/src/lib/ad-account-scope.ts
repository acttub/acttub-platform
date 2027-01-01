import { text } from './rows'

/** 지금 광고를 내는 인스타 광고 계정과 그것을 확인한 날. */
export const OBSERVED_ACTIVE_INSTAGRAM_ACCOUNT = { id: 'act_1030642832707168', label: '리뉴얼·대본 연습 광고', observedAt: '2026-09-27' }

/** 수집한 광고 숫자가 지금 광고를 내는 계정의 것인가. 아니거나 모르면 화면이 경고를 적는다. */
export function describeAdAccountScope(account: unknown) {
  const { id, label, observedAt } = OBSERVED_ACTIVE_INSTAGRAM_ACCOUNT
  const sourceAccountId = text(account)?.replace(/^(?!act_)/, 'act_') ?? null
  const scope = { sourceAccountId, sourceLabel: `수집 계정 ${sourceAccountId ?? 'ID 미확인'}` }
  if (!sourceAccountId) return { ...scope, state: 'unknown', warning: '광고 수집 계정 ID를 확인할 수 없어 이 값이 현재 광고 전체인지 판단할 수 없다. 0원·설치값을 현재 광고 성과로 해석하지 않는다.' }
  if (sourceAccountId === id) return { ...scope, state: 'matched', warning: null }
  return { ...scope, state: 'mismatched', warning: `${observedAt} 확인: ${label} 계정 ${id}은 자동 수집 미연결. 이 화면의 지출·설치값은 연결된 다른 계정 ${sourceAccountId}의 데이터이며 현재 광고 성과가 아니다.` }
}

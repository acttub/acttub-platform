import { describe, expect, it } from 'vitest'
import { describeAdAccountScope, OBSERVED_ACTIVE_INSTAGRAM_ACCOUNT } from './ad-account-scope'

describe('describeAdAccountScope', () => {
  it('수집 계정이 확인된 현재 광고 계정과 같으면 경고하지 않는다', () => {
    expect(describeAdAccountScope(OBSERVED_ACTIVE_INSTAGRAM_ACCOUNT.id)).toEqual({
      state: 'matched',
      sourceAccountId: OBSERVED_ACTIVE_INSTAGRAM_ACCOUNT.id,
      sourceLabel: `수집 계정 ${OBSERVED_ACTIVE_INSTAGRAM_ACCOUNT.id}`,
      warning: null,
    })
  })

  it('수집 계정이 다르면 확인일과 두 계정 ID를 포함해 현재 광고 성과가 아님을 알린다', () => {
    const result = describeAdAccountScope('act_741177085718599')
    expect(result.state).toBe('mismatched')
    expect(result.warning).toContain('2026-09-27 확인')
    expect(result.warning).toContain('act_1030642832707168')
    expect(result.warning).toContain('act_741177085718599')
    expect(result.warning).toContain('현재 광고 성과가 아니다')
  })

  it('수집 계정 ID가 없으면 0을 현재 광고 성과로 단정하지 않는다', () => {
    const result = describeAdAccountScope(null)
    expect(result).toMatchObject({ state: 'unknown', sourceAccountId: null })
    expect(result.sourceLabel).toContain('미확인')
    expect(result.warning).toContain('현재 광고 전체인지 판단할 수 없다')
    expect(result.warning).toContain('0원·설치값을 현재 광고 성과로 해석하지 않는다')
  })
})

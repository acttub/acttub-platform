import { expect, it } from 'vitest'
import { ACTIVE_AD_ACCOUNT, adAccountState } from './ad-account-scope'

it('모은 광고 숫자가 지금 광고를 내는 계정의 것인지 가른다. 앞에 act_ 가 없어도 같은 계정이다', () => {
  expect([ACTIVE_AD_ACCOUNT, ACTIVE_AD_ACCOUNT.slice(4), 'act_741177085718599', null, ''].map(adAccountState)).toEqual(['matched', 'matched', 'mismatched', 'unknown', 'unknown'])
})

import { text } from './rows'

/** 지금 광고를 내는 메타 광고 계정. 2026-09-27 에 확인했다. */
export const ACTIVE_AD_ACCOUNT = 'act_1030642832707168'

/** 모은 광고 숫자가 지금 광고를 내는 계정의 것인가. 아니거나 모르면 화면이 경고를 적는다. */
export function adAccountState(account: unknown): 'matched' | 'mismatched' | 'unknown' {
  const id = text(account)?.replace(/^(?!act_)/, 'act_')
  return !id ? 'unknown' : id === ACTIVE_AD_ACCOUNT ? 'matched' : 'mismatched'
}

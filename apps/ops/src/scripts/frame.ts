/** 모든 화면의 스크립트: 메뉴 숫자, 고른 기간 이어 가기, 조건만 바꿀 때 제자리, 기억한 화면 다시 열기. */
import { reopenIfRedrawn } from '../lib/ops-refresh'
import { watchPartialNav } from '../lib/partial-nav'
import { carryPeriod, closePicks, showCounts } from '../lib/shell-client'

carryPeriod()
closePicks()
watchPartialNav()
void showCounts()
// 못 물었으면 연 화면을 그대로 둔다. 기준 시각이 화면에 적혀 있다.
reopenIfRedrawn().catch(() => {})

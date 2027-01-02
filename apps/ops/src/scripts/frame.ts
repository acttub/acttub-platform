/** 모든 화면의 스크립트: 단추가 하는 일, 따로 받는 칸, 메뉴 숫자, 고른 기간 이어 가기, 조건만 바꿀 때 제자리, 기억한 화면 다시 열기. */
import { goBack, watchActs } from '../lib/act'
import { watchFilms } from '../lib/film'
import { reopenIfRedrawn } from '../lib/ops-refresh'
import { watchPartialNav } from '../lib/partial-nav'
import { fillParts } from '../lib/parts'
import { carryPeriod, closePicks, showCounts, showTab } from '../lib/shell-client'
import { showLater } from '../lib/toast'

carryPeriod()
closePicks()
showTab()
fillParts()
watchActs() // 조건만 바꾸는 이동(watchPartialNav)보다 먼저 받아야 단추가 주소로 나가지 않는다.
watchPartialNav()
watchFilms()
showLater(goBack)
void showCounts()
document.addEventListener('ops:acted', () => void showCounts())
// 못 물었으면 연 화면을 그대로 둔다. 기준 시각이 화면에 적혀 있다.
reopenIfRedrawn().catch(() => {})

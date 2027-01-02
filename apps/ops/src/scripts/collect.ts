/** 「지금 다시 받기」가 있는 화면(오늘, 시스템): 다시 받기가 끝나면 화면을 새로 연다. */
import { watchSnapshot } from '../lib/ops-refresh'
import { toast } from '../lib/toast'

watchSnapshot(() => {
  document.querySelector('[data-busy]')?.removeAttribute('data-busy')
  toast('자료를 모으는 서버가 답하지 않아요. 잠시 뒤에 다시 눌러 주세요.')
})

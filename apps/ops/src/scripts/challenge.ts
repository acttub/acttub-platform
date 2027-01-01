/** 챌린지 열기: 적는 대로 글자 수와 앱에서 보일 모습을 바꾸고, 쓸 수 없는 첫날을 바로 알린다. */
import { dayTrouble, LINE_MAX, lengthOf, tidyLine, type Taken } from '../lib/challenge-form'
import { $ } from '../lib/client'
import { dayWord, weekday } from '../lib/words'

const form = $<HTMLFormElement>('#open-challenge')
const today = form.dataset.today!
const taken: Taken[] = JSON.parse(form.dataset.taken!)
const value = (name: string) => String(new FormData(form).get(name) ?? '')
const see = (name: string, text: string) => { $(`[data-see="${name}"]`).textContent = text }

function show(): void {
  const line = tidyLine(value('line')), day = value('featured_on'), days = Number(value('duration_days'))
  const length = lengthOf(line), trouble = day ? dayTrouble(day, { days, today, taken }) : null
  $('#line-help').textContent = `${LINE_MAX}자까지 · 지금 ${length}자`
  $('#line-help').className = length > LINE_MAX ? 'wrong' : 'help'
  $('#day-help').textContent = trouble ?? (day ? `${dayWord(day, today)} ${weekday(day)}요일부터 홈의 「이번 주 대사」에 나와요` : '날을 고르면 그날부터 홈의 「이번 주 대사」에 나와요')
  $('#day-help').className = trouble ? 'wrong' : 'help'
  $('[name="featured_on"]').setAttribute('aria-invalid', String(!!trouble))
  $<HTMLButtonElement>('.btn.main', form).disabled = !!trouble || length > LINE_MAX
  see('kind', day ? '이번 주 대사' : '챌린지')
  see('line', line || '대사를 적으면 여기에 보여요')
  $('[data-see="line"]').classList.toggle('blank', !line)
  see('work', [value('work').trim(), value('character').trim()].filter(Boolean).join(' · ') || '작품 · 인물')
  see('days', `같은 대사를 저마다 다르게 연기해요 · ${days}일 동안`)
}
form.addEventListener('input', show)
show()

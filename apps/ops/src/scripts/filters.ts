/** 거르기 서랍: 고를 때마다 몇 개가 나오는지 단추에 적는다. 빈 값은 주소에 남기지 않는다. */
import { ask } from '../lib/client'

const form = document.querySelector<HTMLFormElement>('.filters')
const asked = () => new URLSearchParams([...new FormData(form!)].filter(([, value]) => value) as [string, string][])
form?.addEventListener('change', async () => {
  const query = String(asked())
  const found = await ask(`${form.dataset.asks}?${query}`, '').catch(() => null)
  if (query === String(asked())) form.querySelector('button')!.textContent = found ? `${found.total.toLocaleString('ko-KR')}개 보기` : '보기'
})
form?.addEventListener('submit', (event) => {
  event.preventDefault()
  const query = String(asked())
  location.assign(form.action + (query && `?${query}`))
})

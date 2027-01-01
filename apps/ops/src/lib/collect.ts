/** 「다시 받기」를 누른 요청이면 수집기에 알리고, 고른 것을 지킨 채 결과를 들고 돌아갈 주소를 준다. */
import { requestCollect } from './snapshot-source'

export async function afterCollect({ url, locals }: { url: URL; locals: { form?: FormData | null } }): Promise<string | null> {
  if (locals.form?.get('action') !== 'refresh') return null
  const next = new URLSearchParams(url.searchParams)
  next.set('requested', (await requestCollect()) ? '1' : 'fail')
  return `${url.pathname}?${next}`
}

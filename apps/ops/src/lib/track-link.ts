/** 우리가 올리는 글에 붙일 링크. 이 이름이 가입에 남아 유입 화면에서 몇 명이 왔는지 센다. 브라우저에서만 만들고 저장하지 않는다. */
export const LINK_PLACES = { instagram: '인스타그램', threads: '스레드', x: 'X', email: '메일', other: '그 밖' }
export const LINK_GOALS = { app: '앱 받기', web: '웹 첫 화면' }

/** 웹은 영어와 숫자, 이음표로 된 64자까지의 이름만 받아 둔다(apps/web 의 store-links.ts). 띄어쓰기와 대문자는 여기서 바꿔 준다. */
export const linkName = (typed: string): string => typed.trim().toLowerCase().replace(/\s+/g, '-')
export function wrongName(typed: string): string | null {
  const name = linkName(typed)
  if (name.length > 64) return '64자까지 쓸 수 있어요'
  return !name || /^[a-z0-9][a-z0-9_-]*$/.test(name) ? null : '영어와 숫자, -만 쓸 수 있어요'
}

export function trackLink(where: string, goal: string, typed: string): string | null {
  const name = linkName(typed)
  if (!name || wrongName(typed)) return null
  const mark = new URLSearchParams({ utm_source: where, utm_medium: where === 'email' ? 'email' : where === 'other' ? 'link' : 'social', utm_campaign: name })
  return `https://acttub.com/${goal === 'app' ? 'app' : ''}?${mark}`
}

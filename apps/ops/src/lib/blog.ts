/** 블로그의 이름표와 한도, 주소. 화면 스크립트도 쓰므로 서버 것을 불러오지 않는다. */
export const CATEGORIES = { practice: '연습법', admissions: '입시', audition: '오디션', news: '소식' }
export const APP_CTAS = { coaching: '코칭', reading: '리딩', challenge: '챌린지', none: '없음' }
export const STATUS_LABEL = { draft: '쓰는 중', published: '게시됨' }
export const LIMITS = { slug: 80, title: 120, summary: 160, body: 100_000 }
/** 서버는 쓰는 중인 글도 이 칸들이 모두 있어야 받는다. 물어보는 순서이기도 하다. */
export const NEEDED = { title: '제목', body_markdown: '본문', summary: '검색에 보일 한 줄', slug: '주소' }

export const SLUG_HELP = '주소는 영어 소문자와 숫자, 하이픈(-)으로 적어 주세요. 예: practice-alone'
export const isSlug = (value: string): boolean => value.length <= LIMITS.slug && /^[a-z0-9]+(-[a-z0-9]+)*$/.test(value)
/** 올린 그림의 주소는 웹의 경로(`/v2/blog/images/…`)로 온다. */
export const isImageUrl = (value: string): boolean => /^(https:\/\/|\/(?!\/))\S+$/i.test(value)
export const publicUrl = (path: string): string => (path.startsWith('/') ? `https://acttub.com${path}` : path)
export const addressOf = (slug: string): string => `acttub.com/blog/${slug}`

/** 서버와 같은 셈: 빈칸을 뺀 500자에 1분, 적어도 1분. */
export const readingMinutes = (body: string): number => Math.max(1, Math.ceil([...body.replace(/\s/g, '')].length / 500))

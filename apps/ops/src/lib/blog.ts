/** 블로그의 이름표와 한도, 주소. 화면 스크립트도 쓰므로 서버 것을 불러오지 않는다. */
export const CATEGORIES = { practice: '연습법', admissions: '입시', audition: '오디션', news: '소식' }
export const APP_CTAS = { coaching: '코칭', reading: '리딩', challenge: '챌린지', none: '없음' }
export const STATUS_LABEL = { draft: '임시저장', published: '게시됨' }
export const LIMITS = { slug: 80, title: 120, summary: 160, body: 100_000 }

export const isSlug = (value: string): boolean => value.length <= LIMITS.slug && /^[a-z0-9]+(-[a-z0-9]+)*$/.test(value)
export const publicUrl = (path: string): string => `https://acttub.com${path}`

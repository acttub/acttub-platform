/** 최근 24시간 앱 첫 실행(first_open)의 출처 보고서와, 광고에 붙일 추적 링크. */
import { kstHm } from './days'

export const ACQUISITION_GROUP_LABELS = {
  paid_instagram: '인스타그램 광고',
  email: '메일',
  instagram_non_paid: '인스타그램 · 광고 여부 미확인',
  acttub_web_lost: 'acttub_web · 원출처 유실',
  unknown: '미확인 · direct / not set',
  google_play_organic: 'Google Play 자연 유입',
  other: '기타',
}
export type AcquisitionGroup = keyof typeof ACQUISITION_GROUP_LABELS

/** 광고는 source 와 medium 이 둘 다 정해 둔 값일 때만 인정한다. referrer 나 캠페인 이름으로 짐작하지 않는다. */
export function acquisitionGroupFor(row: { source: string; medium: string }): AcquisitionGroup {
  const source = row.source.trim().toLowerCase(), medium = row.medium.trim().toLowerCase(), instagram = ['instagram', 'ig'].includes(source)
  if (instagram && ['paid_social', 'paid', 'cpc', 'ppc'].includes(medium)) return 'paid_instagram'
  if (medium === 'email') return 'email'
  if (instagram) return 'instagram_non_paid'
  if (source === 'acttub_web') return 'acttub_web_lost'
  if (['', '(direct)', 'direct', '(not set)', 'not set', 'not_set'].includes(source)) return 'unknown'
  if (['google-play', 'google_play'].includes(source) && medium === 'organic') return 'google_play_organic'
  return 'other'
}

export const formatKstWindow = (start: string | null, end: string | null) => (start && end ? `${kstHm(start)} ~ ${kstHm(end)} KST` : '—')

export function validateTrackingSlug(value: string, required = true): string | null {
  const slug = value.trim()
  if (!slug) return required ? '필수 입력입니다.' : null
  if (slug.includes('@')) return '이메일 주소나 개인정보를 넣지 마세요.'
  return /^[a-z0-9][a-z0-9_-]{0,63}$/.test(slug) ? null : '영문 소문자·숫자·_·-만 사용하세요(최대 64자).'
}

export function buildTrackingUrl(channel: string, campaign: string, content = ''): string {
  const error = validateTrackingSlug(campaign) ?? validateTrackingSlug(content, false)
  if (error) throw new Error(error)
  const [source, medium] = channel === 'instagram' ? ['instagram', 'paid_social'] : ['acttub', 'email']
  const params = new URLSearchParams({ utm_source: source, utm_medium: medium, utm_campaign: campaign.trim() })
  if (content.trim()) params.set('utm_content', content.trim())
  return `https://acttub.com/app?${params}`
}

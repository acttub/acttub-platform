import { describe, expect, it } from 'vitest'
import {
  acquisitionGroupFor,
  buildTrackingUrl,
  formatKstWindow,
  validateTrackingSlug,
} from './acquisition-attribution'
import { parseAcquisitionAttribution } from './acquisition-report'

// 아래 fixture는 운영 데이터가 아닌 테스트 전용 synthetic 데이터다.
const syntheticReport = {
  ok: true,
  error: null,
  metric: 'first_open',
  fetched_at: '2026-09-27T01:30:00.000Z',
  window_start: '2026-09-26T01:00:00.000Z',
  window_end: '2026-09-27T01:00:00.000Z',
  timezone: 'Asia/Seoul',
  granularity: 'minute',
  provisional: true,
  total: 29,
  rows: [
    { platform: 'ANDROID', source: 'instagram', medium: 'paid_social', campaign: '20260927_test', first_opens: 4 },
    { platform: 'IOS', source: 'IG', medium: 'CPC', campaign: '20260927_test', first_opens: 3 },
    { platform: 'ANDROID', source: 'acttub', medium: 'email', campaign: 'mail_01', first_opens: 2 },
    { platform: 'ANDROID', source: 'instagram', medium: 'social', campaign: '(not set)', first_opens: 5 },
    { platform: 'IOS', source: 'acttub_web', medium: 'referral', campaign: '(not set)', first_opens: 6 },
    { platform: 'ANDROID', source: '(direct)', medium: '(none)', campaign: '(not set)', first_opens: 1 },
    { platform: 'ANDROID', source: 'google-play', medium: 'organic', campaign: '(not set)', first_opens: 7 },
    { platform: 'IOS', source: 'newsletter', medium: 'referral', campaign: 'fall', first_opens: 1 },
  ],
  quality: {
    subject_to_thresholding: false,
    data_loss_from_other_row: false,
    sampled: false,
  },
}

const appSection = (report: unknown = syntheticReport) => ({ ok: true, error: null, data: { acquisition_24h: report } })

describe('parseAcquisitionAttribution', () => {
  it('synthetic fixture를 명시적 출처 그룹으로만 분류하고 rows 합계를 검증한다', () => {
    const result = parseAcquisitionAttribution(appSection(), Date.parse('2026-09-27T02:00:00.000Z'))
    expect(result.status).toBe('ready')
    expect(result.total).toBe(29)
    expect(result.groups).toEqual({
      paid_instagram: 7,
      email: 2,
      instagram_non_paid: 5,
      acttub_web_lost: 6,
      unknown: 1,
      google_play_organic: 7,
      other: 1,
    })
  })

  it('인스타 광고는 source와 medium allowlist가 모두 맞아야 하며 referrer/campaign으로 추정하지 않는다', () => {
    expect(acquisitionGroupFor({ source: 'instagram', medium: 'ppc' })).toBe('paid_instagram')
    expect(acquisitionGroupFor({ source: 'facebook', medium: 'paid_social' })).toBe('other')
    expect(acquisitionGroupFor({ source: 'instagram', medium: 'referral' })).toBe('instagram_non_paid')
  })

  it('실제 0은 0으로 유지한다', () => {
    const zero = { ...syntheticReport, total: 0, rows: [] }
    const result = parseAcquisitionAttribution(appSection(zero), Date.parse('2026-09-27T02:00:00.000Z'))
    expect(result.status).toBe('ready')
    expect(result.total).toBe(0)
    expect(result.groups.paid_instagram).toBe(0)
  })

  it('새 필드 없음과 수집 실패를 0으로 바꾸지 않는다', () => {
    const waiting = parseAcquisitionAttribution({ ok: true, error: null, data: {} })
    expect(waiting).toMatchObject({ status: 'waiting', total: null })
    expect(waiting.groups.paid_instagram).toBeNull()

    const failed = parseAcquisitionAttribution({ ok: false, error: 'GA4 403', data: null })
    expect(failed).toMatchObject({ status: 'failed', total: null, error: 'GA4 403' })
  })

  it('1시간 초과 수집값은 stale로 명시하되 실제 보고서 값은 보존한다', () => {
    const result = parseAcquisitionAttribution(appSection(), Date.parse('2026-09-27T02:31:00.000Z'))
    expect(result).toMatchObject({ status: 'stale', total: 29, staleMinutes: 61 })
  })

  it('malformed partial과 total 불일치를 유효한 0으로 취급하지 않는다', () => {
    const malformed = {
      ...syntheticReport,
      total: 29,
      rows: [...syntheticReport.rows.slice(0, 1), { platform: 'IOS', source: 'ig', medium: 'cpc', campaign: 'x', first_opens: '3' }],
    }
    const partial = parseAcquisitionAttribution(appSection(malformed), Date.parse('2026-09-27T02:00:00.000Z'))
    expect(partial).toMatchObject({ status: 'invalid', partial: true, total: null })
    expect(partial.error).toContain('행 1개 형식 오류')

    const mismatch = parseAcquisitionAttribution(appSection({ ...syntheticReport, total: 30 }), Date.parse('2026-09-27T02:00:00.000Z'))
    expect(mismatch).toMatchObject({ status: 'invalid', total: null })
    expect(mismatch.error).toContain('rows 합계 29')
  })

  it('24시간 구간과 고정 계약이 깨지면 invalid다', () => {
    const result = parseAcquisitionAttribution(appSection({
      ...syntheticReport,
      metric: 'session_start',
      window_start: '2026-09-26T02:00:00.000Z',
      provisional: false,
    }))
    expect(result.status).toBe('invalid')
    expect(result.error).toContain('metric이 first_open이 아님')
    expect(result.error).toContain('정확히 24시간이 아님')
    expect(result.error).toContain('provisional이 true가 아님')
  })

  it('thresholding·기타 행 손실·sampling 경고를 노출한다', () => {
    const report = {
      ...syntheticReport,
      quality: { subject_to_thresholding: true, data_loss_from_other_row: true, sampled: true },
    }
    const result = parseAcquisitionAttribution(appSection(report), Date.parse('2026-09-27T02:00:00.000Z'))
    expect(result.qualityWarnings).toHaveLength(3)
    expect(result.qualityWarnings.join(' ')).toContain('임계값')
    expect(result.qualityWarnings.join(' ')).toContain('잘렸을 수 있음')
  })
})

describe('표시와 추적 링크', () => {
  it('조회 구간을 KST 분 단위로 표시한다', () => {
    expect(formatKstWindow('2026-09-26T01:00:00.000Z', '2026-09-27T01:00:00.000Z'))
      .toBe('9/26 10:00 ~ 9/27 10:00 KST')
  })

  it('URLSearchParams 규칙과 채널별 UTM을 적용한다', () => {
    expect(buildTrackingUrl('instagram', '20260927_test', 'creative_a')).toBe(
      'https://acttub.com/app?utm_source=instagram&utm_medium=paid_social&utm_campaign=20260927_test&utm_content=creative_a'
    )
    expect(buildTrackingUrl('email', '20260927_test')).toBe(
      'https://acttub.com/app?utm_source=acttub&utm_medium=email&utm_campaign=20260927_test'
    )
  })

  it('slug 밖 문자와 이메일·개인정보 형태 입력을 거부한다', () => {
    expect(validateTrackingSlug('person@example.com')).toContain('개인정보')
    expect(validateTrackingSlug('가을 캠페인')).toContain('영문 소문자')
    expect(validateTrackingSlug('ok_slug-1')).toBeNull()
    expect(() => buildTrackingUrl('instagram', 'person@example.com')).toThrow()
  })
})

describe('최근 24시간 보고서의 경계와 오류 순서', () => {
  const row = { platform: 'IOS', source: 'IG', medium: 'cpc', campaign: 'a', first_opens: 4, extra: 'x' }
  const end = '2026-12-26T00:00:00Z'
  const report = { ...syntheticReport, window_start: '2026-12-25T00:00:00Z', window_end: end, fetched_at: end, rows: [row], total: 4 }
  const read = (changes: Record<string, unknown>, age = 0) => parseAcquisitionAttribution(appSection({ ...report, ...changes }), Date.parse(end) + age)
  const warning = '표본 추출된 보고서라 실제 전체와 다를 수 있음'

  it('날짜만 있는 수집 시각과 추가 필드를 보존하고 정확히 60분까지는 최신이다', () => {
    const ready = read({ fetched_at: '2026-12-26' }, 3_600_000)
    expect(ready).toMatchObject({ status: 'ready', fetchedAt: '2026-12-26', total: 4, staleMinutes: null })
    expect(ready.rows).toEqual([row])
    expect(read({}, 3_600_001)).toMatchObject({ status: 'stale', total: 4, staleMinutes: 60 })
    for (const window_end of ['2026-12-25T23:59:59.999Z', '2026-12-26T00:00:00.001Z']) {
      expect(read({ window_end })).toMatchObject({ status: 'invalid', total: null, error: '조회 구간이 정확히 24시간이 아님' })
    }
  })

  it('수집 실패, 잘못된 합계, 품질 오류를 구별한다', () => {
    expect(read({ ok: false, error: ' 실패 ' })).toMatchObject({ status: 'failed', total: null, error: '실패', rows: [] })
    expect(read({ total: 7 })).toMatchObject({ status: 'invalid', total: null, error: 'total 7과 rows 합계 4이 다름' })
    expect(read({ quality: { sampled: true } })).toMatchObject({
      status: 'invalid', error: 'quality 플래그 형식이 올바르지 않음', qualityWarnings: [warning],
    })
  })

  it('깨진 행만 빼고 정상 행과 경고를 유지하되 모든 합계를 숨긴다', () => {
    const rows = [row, { ...row, first_opens: '3' }]
    expect(read({ rows })).toMatchObject({ status: 'invalid', rows: [row], partial: true, total: null, error: '행 1개 형식 오류' })
    const mixed = read({ rows, quality: { sampled: true }, metric: 'bad', window_end: '2026-12-26T00:00:01Z', total: 7 })
    expect(mixed).toMatchObject({
      status: 'invalid', statusMessage: '부분 데이터 · 형식 오류', rows: [row], partial: true, total: null, qualityWarnings: [warning],
      error: 'metric이 first_open이 아님 · quality 플래그 형식이 올바르지 않음 · 행 1개 형식 오류 · 조회 구간이 정확히 24시간이 아님',
    })
    expect(Object.values(mixed.groups)).toEqual(Array(7).fill(null))
    expect(read({ rows: [null, 1] })).toMatchObject({ partial: false, error: '행 2개 형식 오류', rows: [] })
  })

  it('필드 오류는 한 번씩 정해진 순서로 나열한다', () => {
    const invalid = parseAcquisitionAttribution(appSection({ ok: true }))
    expect(invalid.error).toBe([
      'metric이 first_open이 아님', 'fetched_at이 올바른 ISO 시각이 아님', 'window_start가 올바른 ISO 시각이 아님',
      'window_end가 올바른 ISO 시각이 아님', 'timezone이 비어 있음', 'granularity가 minute이 아님', 'provisional이 true가 아님',
      'total이 0 이상의 정수가 아님', 'rows가 배열이 아님', 'quality 플래그 형식이 올바르지 않음',
    ].join(' · '))
    expect(read({ rows: null })).toMatchObject({ error: 'rows가 배열이 아님 · total 4과 rows 합계 0이 다름' })
  })
})

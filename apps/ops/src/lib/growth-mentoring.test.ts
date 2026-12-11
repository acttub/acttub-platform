import { describe, expect, it } from 'vitest'
import { deriveMentoringAds, deriveMentoringReport, parseMentoringRange } from './growth-mentoring'

// 아래 fixture는 운영 데이터가 아닌 테스트 전용 synthetic 데이터다.
const AS_OF = new Date('2026-10-08T18:00:00+09:00').getTime()
const core = {
  signup_rows: [
    // 9/14 주 · iOS · 코칭 업로드 → 대화 마무리(9/15) → 9/18 리딩 → 9/30 리딩 (3회, 다른 날)
    { actor: '배우 i1', signup_at: '2026-09-15T01:00:00Z', platform: '앱', device: 'iOS 앱', first_upload_at: '2026-09-15T02:00:00Z' },
    // 9/28 주 · Android · 리딩 완료 1회
    { actor: '배우 a1', signup_at: '2026-09-29T01:00:00Z', platform: '앱', device: '안드로이드 앱', first_upload_at: null },
    // 10/5 주 · 웹 · 가입만
    { actor: '배우 w1', signup_at: '2026-10-06T01:00:00Z', platform: '웹', device: '기록 없음', first_upload_at: null },
    // 기간 밖 가입
    { actor: '배우 old', signup_at: '2026-09-01T01:00:00Z', platform: '앱', device: 'iOS 앱', first_upload_at: null },
  ],
  activity_rows: [
    { activity_id: 'coaching:p1', actor: '배우 i1', feature: 'coaching', status: 'analyzed', created_at: '2026-09-15T02:10:00Z' },
    { activity_id: 'reading:r1', actor: '배우 i1', feature: 'reading', status: 'in_progress', created_at: '2026-09-18T02:10:00Z' },
    { activity_id: 'reading:r2', actor: '배우 i1', feature: 'reading', status: 'completed', created_at: '2026-09-30T02:10:00Z' },
    { activity_id: 'reading:r3', actor: '배우 a1', feature: 'reading', status: 'completed', created_at: '2026-10-07T02:10:00Z' },
    { activity_id: 'reading:r4', actor: '배우 old', feature: 'reading', status: 'completed', created_at: '2026-09-02T02:10:00Z' },
  ],
  sessions: [{ practice_session_id: 'p1', coach_status: 'closed' }],
  signup_attributions: [{ actor: '배우 a1', channel: 'facebook.business', campaign: 'Android 앱 설치 릴스' }],
}

describe('parseMentoringRange', () => {
  it('비면 9/14 ~ 오늘, 미래는 오늘로 자르고 뒤집히면 바로잡는다', () => {
    expect(parseMentoringRange(null, null, AS_OF)).toMatchObject({ from: '2026-09-14', to: '2026-10-08' })
    expect(parseMentoringRange('2026-10-20', '2026-09-01', AS_OF)).toMatchObject({ from: '2026-09-01', to: '2026-10-08' })
    expect(parseMentoringRange('bad', '2026-12-01', AS_OF)).toMatchObject({ from: '2026-09-14', to: '2026-10-08' })
  })
})

describe('deriveMentoringReport', () => {
  const view = deriveMentoringReport(core, { from: '2026-09-14', to: '2026-10-08', asOfMs: AS_OF })
  if (view.status !== 'ready') throw new Error('ready 여야 한다')

  it('기간 안 가입 코호트를 단계마다 가입 대비로 센다', () => {
    expect(view.total.counts).toEqual({
      signup: 3, started: 2, uploaded: 1, coachStarted: 1, coachCompleted: 1, completed: 2, repeated2: 1, repeated3: 1, returned: 1,
    })
    expect(view.byPlatform.map((r) => [r.key, r.counts.signup])).toEqual([['iOS', 1], ['Android', 1], ['웹', 1]])
  })

  it('월요일 시작 주로 묶고, 끝나지 않은 주는 partial', () => {
    expect(view.weekly.map((w) => [w.start, w.end, w.partial, w.counts.signup])).toEqual([
      ['2026-09-14', '2026-09-20', false, 1],
      ['2026-09-28', '2026-10-04', false, 1],
      ['2026-10-05', '2026-10-08', true, 1],
    ])
  })

  it('첫 완료 후 N일 재연습은 N일이 지난 사람만 분모에 넣는다', () => {
    // i1: 9/15 첫 완료 → 9/18 재연습(7일 안, 다른 날). a1: 10/7 첫 완료 → 아직 7일이 안 지나 분모에서 빠진다.
    expect(view.retention).toEqual([
      { days: 7, eligible: 1, repeated: 1, laterDay: 1, completers: 2 },
      { days: 14, eligible: 1, repeated: 1, laterDay: 1, completers: 2 },
    ])
  })

  it('첫 연습 기능과 반복 사용자의 기능 구성을 센다', () => {
    expect(view.firstFeature).toEqual([{ feature: '코칭', users: 1 }, { feature: '리딩', users: 1 }])
    expect(view.repeatMix).toEqual([{ label: '리딩+코칭', users: 1 }])
  })

  it('귀속 기록을 소스·캠페인·플랫폼으로 나눈다', () => {
    expect(view.coverage).toMatchObject({ recorded: 1, identified: 1, unattributed: 0, missing: 1, webUnrecorded: 1 })
    expect(view.bySourceCampaign[0]).toMatchObject({ source: 'facebook.business', campaign: 'Android 앱 설치 릴스', platform: 'Android' })
  })

  it('서버가 프로필 칸을 주지 않으면 프로필별은 0 대신 unavailable', () => {
    expect(view.profile.status).toBe('unavailable')
  })

  it('가입 프로필별로 같은 단계를 세고, 방향 조합은 한 묶음 · 프로필 없음과 고르지 않음을 나눈다', () => {
    const withProfile = {
      ...core,
      signup_rows: [
        { ...core.signup_rows[0], experience: 'exam_prep', goal: 'audition', directions: ['stage', 'media'] },
        { ...core.signup_rows[1], experience: 'exam_prep', goal: null, directions: ['media'] },
        { ...core.signup_rows[2], experience: null, goal: null, directions: [] },
        { ...core.signup_rows[3], experience: 'over_5y', goal: 'professional', directions: ['stage'] },
      ],
    }
    const v = deriveMentoringReport(withProfile, { from: '2026-09-14', to: '2026-10-08', asOfMs: AS_OF })
    if (v.status !== 'ready' || v.profile.status !== 'ready') throw new Error('ready 여야 한다')
    expect(v.profile.withProfile).toBe(2) // 기간 밖 가입(over_5y)은 빠진다
    expect(v.profile.experience.map((r) => [r.key, r.counts.signup, r.counts.returned])).toEqual([['입시생', 2, 1], ['프로필 없음', 1, 0]])
    expect(v.profile.goal.map((r) => [r.key, r.counts.signup, r.counts.repeated2])).toEqual([
      ['공연·오디션', 1, 1], ['고르지 않음', 1, 0], ['프로필 없음', 1, 0],
    ])
    expect(v.profile.direction.map((r) => [r.key, r.counts.signup])).toEqual([['매체', 1], ['매체+무대', 1], ['프로필 없음', 1]])
    // 묶음 합은 가입 수와 같다
    for (const axis of [v.profile.experience, v.profile.goal, v.profile.direction]) {
      expect(axis.reduce((sum, r) => sum + r.counts.signup, 0)).toBe(v.total.counts.signup)
    }
  })

  it('signup_rows 가 없으면 0 대신 unavailable', () => {
    expect(deriveMentoringReport({ activity_rows: [] }, { from: '2026-09-14', to: '2026-10-08', asOfMs: AS_OF }).status).toBe('unavailable')
  })
})

describe('deriveMentoringAds', () => {
  const ads = {
    account: { name: 'Test Act' },
    ads: [
      { ad_id: '1', ad_name: '릴스 | iOS 앱 설치', campaign_name: 'iOS 앱 설치', destination_type: 'APP', effective_status: 'ACTIVE',
        start_time: '2026-10-04T19:00:00+0900', end_time: '2026-10-07T19:00:00+0900', spend: 30000, impressions: 6000, link_clicks: 120, landing_page_views: 0, app_installs: 60 },
      { ad_id: '2', ad_name: '캐러셀\n둘째 줄', campaign_name: '웹 방문', destination_type: 'WEBSITE', effective_status: 'PAUSED',
        start_time: '2026-09-21T10:00:00+0900', end_time: '2026-09-24T10:00:00+0900', spend: 20000, impressions: 4000, link_clicks: 400, landing_page_views: 250, app_installs: 0 },
      // 기간 전에 끝난 광고는 뺀다
      { ad_id: '3', ad_name: '옛 광고', campaign_name: '옛', destination_type: 'WEBSITE', start_time: '2026-08-01T10:00:00+0900', end_time: '2026-08-05T10:00:00+0900', spend: 9000, impressions: 900, link_clicks: 9 },
    ],
  }
  it('기간과 집행 기간이 겹치는 광고만 CTR·CPC·설치당 비용과 함께 고른다', () => {
    const view = deriveMentoringAds(ads, { from: '2026-09-14', to: '2026-10-08' })
    if (view.status !== 'ready') throw new Error('ready 여야 한다')
    expect(view.rows.map((r) => [r.id, r.name, r.destination, r.ctr, r.cpc, r.cpi])).toEqual([
      ['1', '릴스 | iOS 앱 설치', '앱 설치', 0.02, 250, 500],
      ['2', '캐러셀', '웹 방문', 0.1, 50, null],
    ])
    expect(view.totals).toEqual([
      { destination: '앱 설치', ads: 1, spend: 30000, impressions: 6000, clicks: 120, landing: 0, installs: 60 },
      { destination: '웹 방문', ads: 1, spend: 20000, impressions: 4000, clicks: 400, landing: 250, installs: 0 },
    ])
  })
  it('수집본이 없으면 unavailable', () => {
    expect(deriveMentoringAds(null, { from: '2026-09-14', to: '2026-10-08' }).status).toBe('unavailable')
  })
})

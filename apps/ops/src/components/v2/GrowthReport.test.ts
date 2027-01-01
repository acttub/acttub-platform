import { experimental_AstroContainer as AstroContainer } from 'astro/container'
import { describe, expect, it, vi } from 'vitest'
import { deriveMentoringAds, deriveMentoringReport } from '../../lib/growth-mentoring'
import GrowthPage from '../../pages/ops/growth.astro'
import GrowthReport from './GrowthReport.astro'
import MentoringAgenda from './MentoringAgenda.astro'

// 화면 전체를 그릴 때는 수집본에 아무 구역도 없는 것으로 둔다.
vi.mock('../../lib/ops-data', async (original) => ({
  ...(await original<object>()), readSnapshot: async () => ({ snapshot: { generated_at: '2026-10-08T09:00:00Z', sections: {} }, snapshotStale: false }),
}))
const container = await AstroContainer.create()

// 아래 fixture는 운영 데이터가 아닌 테스트 전용 synthetic 데이터다.
const AS_OF = new Date('2026-10-08T18:00:00+09:00').getTime()
const core = {
  signup_rows: [
    { actor: '배우 i1', signup_at: '2026-09-15T01:00:00Z', platform: '앱', device: 'iOS 앱', first_upload_at: null },
    { actor: '배우 a1', signup_at: '2026-09-29T01:00:00Z', platform: '앱', device: '안드로이드 앱', first_upload_at: null },
  ],
  activity_rows: [
    { activity_id: 'reading:r1', actor: '배우 i1', feature: 'reading', status: 'completed', created_at: '2026-09-15T02:00:00Z' },
    { activity_id: 'reading:r2', actor: '배우 i1', feature: 'reading', status: 'completed', created_at: '2026-09-17T02:00:00Z' },
  ],
  sessions: [],
  signup_attributions: [{ actor: '배우 a1', channel: 'facebook.business', campaign: '<b>캠페인</b>' }],
}
const range = { from: '2026-09-14', to: '2026-10-08' }

describe('GrowthReport', () => {
  const report = deriveMentoringReport(core, { ...range, asOfMs: AS_OF })
  const ads = deriveMentoringAds({ ads: [{ ad_id: '1', ad_name: '<img src=x onerror=alert(1)>', campaign_name: 'c', destination_type: 'APP',
    start_time: '2026-10-01T10:00:00+0900', end_time: '2026-10-03T10:00:00+0900', spend: 1000, impressions: 100, link_clicks: 5, app_installs: 2 }] }, range)

  const render = (report: unknown) => container.renderToString(GrowthReport, { props: { report, ads } })

  it('외부 문자열은 escape 한다', async () => {
    const html = await render(report)
    expect(html).not.toContain('<img src=x')
    expect(html).toContain('&lt;img src=x onerror=alert(1)&gt;')
    expect(html).not.toContain('<b>캠페인</b>')
  })

  it('맨 위 한 줄은 연습을 시작하지 않은 사람과 다른 날 재연습을 말한다', async () => {
    expect(await render(report)).toContain('가입한 2명 중 <b>1명(50%)</b>이 코칭·리딩·챌린지 중 아무것도 시작하지 않았고, 종합 다른 날 재이용은 <b>50%</b>(1명)이다.')
  })

  it('프로필 칸이 없는 응답이면 프로필별 섹션은 경고를 그린다', async () => {
    expect(await render(report)).toContain('가입 프로필(연기 경력·목표·방향)을 주지 않는다')
  })

  it('프로필별 섹션은 재연습한 사람의 묶음과 표를 그린다', async () => {
    const withProfile = {
      ...core,
      signup_rows: [
        { ...core.signup_rows[0], experience: 'exam_prep', goal: 'audition', directions: ['stage'] },
        { ...core.signup_rows[1], experience: null, goal: null, directions: [] },
      ],
    }
    const html = await render(deriveMentoringReport(withProfile, { ...range, asOfMs: AS_OF }))
    expect(html).toContain('프로필을 남긴 사람 <b>1명(50%)</b>')
    expect(html).toContain('<li><span>연기 경력</span>입시생 <b>1</b></li>')
    expect(html).toContain('프로필 없음<span class="gm-tag">적음</span>')
  })

  it('출처 기록은 식별·미귀속 하위 구분과 진짜 누락 숫자를 보인다', async () => {
    const row = (actor: string) => ({
      actor, signup_at: '2026-10-14T01:00:00.000000Z', platform: '앱', device: 'iOS 앱', first_upload_at: null,
      experience: 'y1_to_3', goal: 'audition', directions: ['media'], signup_client: 'app/0.1.4',
    })
    const html = await render(deriveMentoringReport(
      { signup_rows: [row('배우 s1'), row('배우 s4')], activity_rows: [], signup_attributions: [{ actor: '배우 s1', channel: 'unattributed', source: 'airbridge', recorded_via: 'server' }] },
      { from: '2026-10-01', to: '2026-10-15', asOfMs: new Date('2026-10-15T12:00:00+09:00').getTime() },
    ))
    expect(html).toContain('진짜 누락 1명')
    expect(html).toContain('서버가 채움 1')
  })
})

describe('그로스 화면', () => {
  it('운영 데이터가 없으면 경고만 그린다', async () => {
    const html = await container.renderToString(GrowthPage, { request: new Request('http://localhost/ops/growth') })
    expect(html).toContain('운영 DB 데이터를 읽지 못했다 · 0명으로 대체하지 않음')
    expect(html).not.toContain('gm-table')
  })
})

describe('MentoringAgenda', () => {
  it('10/12 멘토링 논의 묶음에 실험 D와 질문을 담는다', async () => {
    const html = await container.renderToString(MentoringAgenda)
    expect(html).toContain('id="mentoring-1012"')
    expect(html).toContain('D. 첫 연습을 짧게 끊어 끝까지 가게')
    expect(html).toContain('A/B 테스트')
    expect(html).not.toContain('실험 후보 A')
  })
})

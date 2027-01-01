import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { KINDS } from './feedback'

const read = (file: string) => readFileSync(new URL(`../${file}`, import.meta.url), 'utf8')

describe('제품별 페이지 구조', () => {
  it.each([
    ['reading', 'reading'],
    ['challenges', 'challenge'],
  ])('%s 전용 페이지는 해당 기능만 렌더한다', (page, id) => {
    const source = read(`pages/ops/${page}.astro`)
    expect(source).toMatch(new RegExp(`<FeatureMetrics\\s+id="${id}"`))
    expect(source.match(/<FeatureMetrics/g)).toHaveLength(1)
    expect(source).not.toContain('<FeedbackDetails')
  })

  it('챌린지 페이지에서 영상 목록으로 이동할 수 있다', () => {
    const challenges = read('pages/ops/challenges.astro')
    expect(challenges).toContain('href="/ops/challenge-videos"')
    expect(challenges).toContain('챌린지 영상 →')
  })

  it('챌린지 영상 페이지는 서명 URL을 SSR에 넣지 않는다', () => {
    const page = read('pages/ops/challenge-videos.astro')
    expect(page).toContain('<video controls preload="metadata" playsinline data-media></video>')
    expect(page).toContain("mountPlayer('challenge-video', '영상')")
  })

  it('기존 리뷰·기타 정보와 전용 페이지는 보존한다', () => {
    const features = read('pages/ops/features.astro')
    expect(features).toContain('<LegacyReviews')
    expect(features).toContain('<FeedbackDetails')
    expect(features).toContain('커뮤니티')
    expect(features).not.toContain('<FeatureMetrics')
  })

  it('코칭 설문 필터는 현재 페이지 안에서 동작한다', () => {
    expect(read('pages/ops/coaching.astro')).toContain('<CoachFeedbackMetrics {snapshot} />')
    expect(read('components/v2/FeedbackDetails.astro')).toContain('action={`${Astro.url.pathname}#feedback`}')
  })

  it('리딩 평가는 기존 리딩 회차 상세(대본·녹음)로 이어진다', () => {
    const feedback = read('components/v2/FeedbackDetails.astro')
    expect(KINDS.reading_rating).toBe('리딩 평가')
    expect(feedback).toContain('Object.entries(KINDS)')
    expect(feedback).toContain('href={`/ops/reading-sessions?session=${item.reading_session_id}#reading-detail`}')
    expect(feedback).not.toContain('/ops/scripts/')
    expect(read('pages/ops/reading-sessions.astro')).toContain('detail.lines.length === 1 && <span class="badge">한 줄로 뭉친 대본</span>')
  })
})

import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'

const read = (file: string) => readFileSync(new URL(`../${file}`, import.meta.url), 'utf8')

describe('제품별 페이지 구조', () => {
  it('상단 메뉴는 개요 다음 코칭·리딩·챌린지를 나란히 둔다', () => {
    const layout = read('layouts/Admin.astro')
    const links = ['/ops', '/ops/coaching', '/ops/reading', '/ops/challenges', '/ops/users']
    const positions = links.map(href => layout.indexOf(`href: '${href}'`))
    expect(positions.every(value => value >= 0)).toBe(true)
    expect(positions).toEqual([...positions].sort((a, b) => a - b))
    expect(layout).toContain("title: '리뷰·기타'")
  })

  it('원본 기록 메뉴에서 코칭·챌린지·리딩을 따로 모은다', () => {
    const layout = read('layouts/Admin.astro')
    expect(layout).toContain('aria-label="원본 기록"')
    for (const title of ['코칭 영상·대화', '챌린지 영상', '리딩 음성·대본']) expect(layout).toContain(title)
    const links = ['/ops/sessions', '/ops/challenge-videos', '/ops/reading-sessions']
    const positions = links.map(href => layout.indexOf(`href: '${href}'`))
    expect(positions.every(value => value >= 0)).toBe(true)
    expect(positions).toEqual([...positions].sort((a, b) => a - b))
    expect(read('pages/ops/sessions.astro')).toContain('<h1>코칭 영상·대화</h1>')
    expect(read('pages/ops/reading.astro')).toContain('href="/ops/reading-sessions"')
  })

  it.each([
    ['reading', 'ReadingMetrics'],
    ['challenges', 'ChallengeMetrics'],
  ])('%s 전용 페이지는 인증·캐시 보호와 해당 기능만 렌더한다', (page, component) => {
    const source = read(`pages/ops/${page}.astro`)
    expect(source).toContain('isLoggedIn(Astro.request)')
    expect(source).toContain("if (!loggedIn) return Astro.redirect('/ops', 302)")
    expect(source).toContain("'Cache-Control', 'private, no-store'")
    expect(source).toMatch(new RegExp(`<${component} \\{snapshot\\}( [^>]*)? />`))
    expect(source).toContain('<ChartScript />')
    expect(source).not.toContain('<FeedbackDetails')
  })

  it('챌린지 페이지에서 영상 목록으로 이동할 수 있다', () => {
    const challenges = read('pages/ops/challenges.astro')
    expect(challenges).toContain('href="/ops/challenge-videos"')
    expect(challenges).toContain('챌린지 영상 →')
  })

  it('챌린지 영상 페이지는 인증 뒤 목록을 요청하고 서명 URL을 SSR에 넣지 않는다', () => {
    const page = read('pages/ops/challenge-videos.astro')
    expect(page.indexOf('isLoggedIn(Astro.request)')).toBeLessThan(page.indexOf('readChallengeVideos(filters)'))
    expect(page).toContain("'Cache-Control', 'private, no-store'")
    expect(page).toContain("'X-Robots-Tag', 'noindex, nofollow'")
    expect(page).toContain("'Referrer-Policy', 'no-referrer'")
    expect(page).toContain('controls preload="metadata"')
    expect(page).not.toContain('src={entry.')
    expect(page).toContain('/ops/challenge-video-playback.json?id=')
  })

  it('영상 보기에서 재생을 시도하고 브라우저가 막으면 명시적 재생 버튼을 제공한다', () => {
    const page = read('pages/ops/challenge-videos.astro')
    expect(page).toContain('await startPlayback(version)')
    expect(page).toContain('await video.play()')
    expect(page).toContain('data-play disabled>영상 재생</button>')
    expect(page).toContain("error.name === 'NotAllowedError'")
    expect(page).toContain('아래 영상 재생 버튼을 눌러 주세요.')
    expect(page).toContain("playButton?.addEventListener('click'")
    expect(page).toContain("block: 'start'")
  })

  it('개요는 기존 6 KPI·추이·퍼널·스프린트·배우 표 형식에 통합 데이터를 연결한다', () => {
    const overview = read('pages/ops/index.astro')
    expect(overview).toContain('deriveUnifiedOverview(snapshot, unit')
    expect(overview).not.toContain('<ProductOverview')
    expect(overview.match(/<article class="overview-kpi/g)).toHaveLength(6)
    for (const section of ['overview-unit', 'trend-title', 'funnels-title', 'goals-title', 'actors-title']) expect(overview).toContain(section)
    for (const href of ['/ops/coaching', '/ops/reading', '/ops/challenges']) expect(overview).toContain(href)
    expect(overview).toContain('같은 배우는 기능 간에도 한 명')
    expect(overview).toContain('통합 지표는 —로 표시하며 코칭 숫자로 대신하지 않습니다')
    expect(overview).toContain('unified.funnels.allApp')
    expect(overview).toContain('const actorRows = unified.actors')
  })

  it('기존 리뷰·기타 정보와 전용 페이지는 보존한다', () => {
    const features = read('pages/ops/features.astro')
    expect(features).toContain('<LegacyReviews')
    expect(features).toContain('<FeedbackDetails')
    expect(features).toContain('커뮤니티')
    expect(features).not.toContain('<ReadingMetrics')
    expect(features).not.toContain('<ChallengeMetrics')
  })

  it('코칭 설문 필터는 현재 페이지 안에서 동작한다', () => {
    expect(read('pages/ops/coaching.astro')).toContain('<CoachFeedbackMetrics {snapshot} />')
    expect(read('components/v2/FeedbackDetails.astro')).toContain('action={`${Astro.url.pathname}#feedback`}')
  })

  it('리딩 평가는 기존 리딩 회차 상세(대본·녹음)로 이어진다', () => {
    const feedback = read('components/v2/FeedbackDetails.astro')
    expect(feedback).toContain('<option value="reading_rating"')
    expect(feedback).toContain('`/ops/reading-sessions?${new URLSearchParams({ session: id })}#reading-detail`')
    expect(feedback).toContain('href={readingHref(item.reading_session_id)}')
    expect(feedback).not.toContain('/ops/scripts/')
    expect(read('pages/ops/reading-sessions.astro')).toContain("detail.lines.length === 1 && <span class=\"badge script-warn\">한 줄로 뭉친 대본</span>")
  })
})

it('고정 메뉴 높이만큼 재생 영역과 리딩 상세 이동 여백을 확보한다', () => {
  const layout = read('layouts/Admin.astro')
  expect(layout).toContain('justify-content: flex-start')
  expect(layout).toContain('new ResizeObserver(updateTopbarHeight).observe(topbar)')
  for (const name of ['reading-sessions', 'challenge-videos']) {
    expect(read(`pages/ops/${name}.astro`)).toContain('scroll-margin-top: calc(var(--ops-topbar-height, 160px) + 16px)')
  }
})

import { describe, expect, it } from 'vitest'
import { MENTORING_AGENDA_CSS, renderMentoringAgenda } from './growth-mentoring-agenda'

describe('renderMentoringAgenda', () => {
  it('10/12 멘토링 논의 묶음에 실험 D와 질문을 담는다', () => {
    const html = renderMentoringAgenda()
    expect(html).toContain('id="mentoring-1012"')
    expect(html).toContain('D. 첫 연습을 짧게 끊어 끝까지 가게')
    expect(html).toContain('A/B 테스트')
    expect(html).not.toContain('실험 후보 A')
    expect(MENTORING_AGENDA_CSS).toContain('.gm-exp')
  })
})

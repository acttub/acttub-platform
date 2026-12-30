import { describe, expect, it } from 'vitest'
import { biggestDrop, funnelFrom } from './funnel'

describe('funnel', () => {
  const rows = [
    { step: '가입', users: 22, users_real: 21 },
    { step: '업로드 확정', users: 4, users_real: 4 },
    { step: '연습 세션', users: 4, users_real: 4 },
    { step: '대화 마무리', users: 3, users_real: 3 },
    { step: '놓친 생각 말함', users: 0, users_real: 0 },
  ]
  it('팀 제외 값을 쓰고, 항상 0인 자기 문장 단계는 퍼널에서 뺀다', () => {
    const steps = funnelFrom(rows)
    expect(steps.map((step) => step.users)).toEqual([21, 4, 4, 3])
    expect(steps[1]).toMatchObject({ label: '영상 업로드', rate: 19, fromTop: 19 })
  })
  it('가장 많이 잃는 단계를 고른다', () => {
    const drop = biggestDrop(funnelFrom(rows))!
    expect(drop.to.step).toBe('업로드 확정')
    expect(drop.lost).toBe(17)
  })
})

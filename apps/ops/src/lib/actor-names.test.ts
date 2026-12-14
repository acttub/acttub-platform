import { describe, expect, it } from 'vitest'
import { parseActorNames } from './actor-names'

describe('parseActorNames', () => {
  it('8자리 가명만, 이름 앞뒤 공백 제거, 빈 이름 제외', () => {
    const names = parseActorNames({ actors: [
      { actor: 'ABCDEF12', name: ' 홍길동 ' },
      { actor: 'zzzz', name: '모양 틀림' },
      { actor: '12345678', name: '  ' },
    ] })
    expect([...names.entries()]).toEqual([['배우 abcdef12', '홍길동']])
  })
  it('모양이 다르면 던진다', () => {
    expect(() => parseActorNames({})).toThrow()
  })
})

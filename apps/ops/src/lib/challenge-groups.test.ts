import { describe, expect, it } from 'vitest'
import { challengeRefOf, groupByChallenge, shortLine } from './challenge-groups'
import type { ChallengeListRow } from './challenge-list'

const challenge = (id: string, state: ChallengeListRow['state']) => ({ id, state, line: '대사', work: '작품' }) as ChallengeListRow

describe('groupByChallenge', () => {
  const list = [
    challenge('aaaaaaaa-0000-0000-0000-000000000000', 'active'),
    challenge('bbbbbbbb-0000-0000-0000-000000000000', 'active'),
    challenge('cccccccc-0000-0000-0000-000000000000', 'ended'),
  ]
  const rows = [
    { id: 1, c: 'cccccccc' },
    { id: 2, c: 'bbbbbbbb' },
    { id: 3, c: 'dddddddd' },
    { id: 4, c: 'bbbbbbbb' },
    { id: 5, c: 'aaaaaaaa' },
  ]

  it('목록 순서대로 묶고 묶음 안은 받은 순서를 지킨다', () => {
    const groups = groupByChallenge(rows, (row) => row.c, list, (row) => row.id.slice(0, 8))
    expect(groups.map((group) => group.key)).toEqual(['aaaaaaaa', 'bbbbbbbb', 'cccccccc', 'dddddddd'])
    expect(groups[1].rows.map((row) => row.id)).toEqual([2, 4])
    expect(groups[3].challenge).toBeNull()
  })

  it('목록이 없으면 처음 나온 순서로만 묶는다', () => {
    const groups = groupByChallenge(rows, (row) => row.c, null, (row) => row.id)
    expect(groups.map((group) => group.key)).toEqual(['cccccccc', 'bbbbbbbb', 'dddddddd', 'aaaaaaaa'])
  })
})

describe('challengeRefOf', () => {
  it('운영 API 와 같은 left(md5(id), 8) 이다', () => {
    // md5('abc') = 900150983cd24fb0d6963f7d28e17f72
    expect(challengeRefOf('abc')).toBe('90015098')
  })
})

describe('shortLine', () => {
  it('첫 줄만 40자로 자른다', () => {
    expect(shortLine('짧은 대사\n둘째 줄')).toBe('짧은 대사')
    expect(shortLine('가'.repeat(45))).toBe(`${'가'.repeat(40)}…`)
  })
})

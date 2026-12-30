import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { actorNames, advisorActorNames, advisorNames, loadPeople, UNKNOWN_ADVISOR } from './people'

const [H1, H1B, H2, HX] = ['a', 'b', 'c', 'd'].map((letter) => letter.repeat(64))
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

describe('자문위원 이름', () => {
  it('한 사람의 해시 여럿을 한 이름으로 읽고, 틀린 해시와 이름 없는 줄은 버린다', () => {
    const names = advisorNames({ advisors: [{ name: '가나', hashes: [H1, H1B.toUpperCase()] }, { name: '다라', hashes: [H2, 'not-a-hash'] }, { name: '', hashes: [HX] }] })
    expect([...names]).toEqual([[H1, '가나'], [H1B, '가나'], [H2, '다라']])
  })

  it('요청 때 OPS_ADVISORS 를 읽는다', () => {
    vi.stubEnv('OPS_ADVISORS', JSON.stringify({ advisors: [{ name: '가나', hashes: [H1] }] }))
    expect(advisorNames().get(H1)).toBe('가나')
  })

  it('화면 가명에 이름을 붙이고, 목록에 없는 해시는 미등록으로 남긴다', () => {
    const actors = [{ actor: 'aaaaaaaa', advisor_hash: H1 }, { actor: 'cccccccc', advisor_hash: HX }]
    expect([...advisorActorNames({ actors }, new Map([[H1, '가나']]))]).toEqual([['배우 aaaaaaaa', '가나'], ['배우 cccccccc', UNKNOWN_ADVISOR]])
  })
})

it('프로필 이름은 8자리 가명만, 앞뒤 공백을 떼고, 빈 이름은 뺀다', () => {
  const actors = [{ actor: 'ABCDEF12', name: ' 홍길동 ' }, { actor: 'zzzz', name: '모양 틀림' }, { actor: '12345678', name: '  ' }, { actor: '87654321', name: null }]
  expect([...actorNames({ actors })]).toEqual([['배우 abcdef12', '홍길동']])
})

it('이름표를 못 받아도 화면은 뜨고 까닭을 준다. 자문단을 모르면 모른다고 알린다', async () => {
  fakeApi({})
  const { people, nameError, advisorError } = await loadPeople()
  expect(people).toMatchObject({ advisorsKnown: false, teamActors: new Set(['배우 aaaaaaaa']), actorNames: new Map(), advisorActors: new Map() })
  expect(nameError).toBe('운영 API actor-names 응답에 actors 가 없다')
  expect(advisorError).toContain('응답 형식')
})

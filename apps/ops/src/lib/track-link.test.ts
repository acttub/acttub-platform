import { expect, it } from 'vitest'
import { linkName, trackLink, wrongName } from './track-link'

it('붙인 이름이 가입에 그대로 남는 링크를 만든다', () => {
  expect(trackLink('instagram', 'app', ' Dec Lines ')).toBe('https://acttub.com/app?utm_source=instagram&utm_medium=social&utm_campaign=dec-lines')
  expect(trackLink('email', 'web', 'news_1')).toBe('https://acttub.com/?utm_source=email&utm_medium=email&utm_campaign=news_1')
})

it('웹이 받지 않는 이름이면 링크 대신 까닭을 준다', () => {
  expect([wrongName('12월 모음'), wrongName('-dec'), wrongName('a'.repeat(65))]).toEqual(['영어와 숫자, -만 쓸 수 있어요', '영어와 숫자, -만 쓸 수 있어요', '64자까지 쓸 수 있어요'])
  expect([wrongName(''), trackLink('x', 'app', ''), trackLink('x', 'app', '모음')]).toEqual([null, null, null])
  expect(linkName(' A  b ')).toBe('a-b')
})

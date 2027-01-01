import { expect, it } from 'vitest'
import { scriptJson } from './script-json'

it('값에 태그가 들어 있어도 스크립트 칸을 닫지 못하고, 다시 읽으면 같은 값이다', () => {
  const value = { title: '</script><b>제목</b>' }
  expect(scriptJson(value)).not.toContain('<')
  expect(JSON.parse(scriptJson(value))).toEqual(value)
})

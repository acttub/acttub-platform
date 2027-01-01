import { expect, it } from 'vitest'
import { snapshot } from '../test/snapshot'
import { coreClock } from './snapshot'

it('live 코어는 지금 시각이 기준이라 일 단위 기준일이 어제가 된다', () => {
  const snap = snapshot([], { core: { source: 'live', as_of: '2026-09-26T01:50+09:00' } })
  const clock = coreClock(snap)
  expect(clock.basisDay).toBe('2026-09-25')
  expect(clock.source).toBe('운영 DB 9/26 01:50 기준')
})

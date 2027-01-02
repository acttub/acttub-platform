import { expect, it } from 'vitest'
import { snapshot } from '../test/snapshot'
import { coreClock } from './snapshot'

it('새벽에 센 숫자는 그날이 덜 찼으므로 전날까지를 꽉 찬 날로 본다', () => {
  expect(coreClock(snapshot([], { core: { source: 'live', as_of: '2026-09-26T01:50+09:00' } }))).toMatchObject({ asOfDay: '2026-09-26', basisDay: '2026-09-25' })
})

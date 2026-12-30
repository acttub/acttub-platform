import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { behind, sharedRead } from './shared-read'

beforeEach(() => vi.useFakeTimers({ toFake: ['Date'], now: 0 }))
afterEach(() => vi.useRealTimers())

/** 부를 때마다 v1, v2, … 를 준다. 1분 동안은 다시 묻지 않고, 5분까지는 직전 값을 바로 준다. */
function source() {
  let release = () => {}
  const state = { fail: false, hold: undefined as Promise<void> | undefined }
  const ask = vi.fn(async (_last?: { value: string }) => {
    const value = `v${ask.mock.calls.length}`
    await state.hold
    if (state.fail) throw new Error('503')
    return { value }
  })
  const read = sharedRead(ask, 60_000, 300_000)
  return {
    ask, state,
    read: async () => (await read()).value,
    pass: (ms: number) => vi.setSystemTime(Date.now() + ms),
    hold: () => { state.hold = new Promise((resolve) => { release = resolve }) },
    release: () => release(),
  }
}
const settled = () => new Promise((resolve) => setTimeout(resolve, 0))

it('값이 없으면 기다려서 받고, 새것인 동안은 다시 부르지 않는다', async () => {
  const { ask, read, pass } = source()
  expect(await read()).toBe('v1')
  pass(59_999)
  expect(await read()).toBe('v1')
  expect(ask).toHaveBeenCalledOnce()
})

it('함께 들어온 요청은 한 번만 부르고, 다음에 부를 때는 직전 값을 넘긴다', async () => {
  const { ask, read, pass } = source()
  expect(await Promise.all([read(), read(), read()])).toEqual(['v1', 'v1', 'v1'])
  pass(300_000)
  expect(await read()).toBe('v2')
  expect(ask.mock.calls).toEqual([[undefined], [{ value: 'v1' }]])
})

it('조금 묵었으면 직전 값을 바로 주고 새 값은 뒤에서 한 번만 받는다', async () => {
  const { ask, read, pass, hold, release } = source()
  await read()
  pass(60_000)
  hold()
  expect([await read(), await read()]).toEqual(['v1', 'v1'])
  expect(ask).toHaveBeenCalledTimes(2)
  release()
  await settled()
  expect(await read()).toBe('v2')
})

it('많이 묵었으면 새 값을 기다린다', async () => {
  const { read, pass } = source()
  await read()
  pass(300_000)
  expect(await read()).toBe('v2')
})

it('뒤에서 받다 실패해도 직전 값을 유지하고 다음 요청이 다시 시도한다', async () => {
  const { read, pass, state } = source()
  await read()
  pass(60_000)
  state.fail = true
  expect(await read()).toBe('v1')
  await settled()
  state.fail = false
  expect(await read()).toBe('v1')
  await settled()
  expect(await read()).toBe('v3')
})

it('뒤에서 화면을 다시 그릴 때는 새 값을 기다린다. 못 받으면 5분까지는 직전 값을 쓴다', async () => {
  const { read, pass, state } = source()
  const readBehind = () => behind.run(true, read)
  await read()
  pass(60_000)
  expect(await readBehind()).toBe('v2')
  state.fail = true
  pass(60_000)
  expect(await readBehind()).toBe('v2')
  pass(300_000)
  await expect(readBehind()).rejects.toThrow('503')
})

it('값이 없을 때 실패하면 오류를 그대로 던진다(화면이 까닭을 적는다)', async () => {
  const { read, state } = source()
  state.fail = true
  await expect(read()).rejects.toThrow('503')
})

it('받은 값은 고칠 수 없어, 한 화면이 한 일이 다음 화면에 번지지 않는다', async () => {
  const read = sharedRead(async () => ({ rows: [{ name: 'a' }, { name: 'b' }] }), 60_000)
  const first = await read()
  expect(() => { first.rows[0].name = 'c' }).toThrow(TypeError)
  expect(() => first.rows.reverse()).toThrow(TypeError)
  expect(await read()).toEqual({ rows: [{ name: 'a' }, { name: 'b' }] })
})

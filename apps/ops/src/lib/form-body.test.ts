import { describe, expect, it } from 'vitest'
import { FormTooLarge, MAX_FORM_BYTES, readForm } from './form-body'

const post = (body: BodyInit) => new Request('https://ops.example/ops', { method: 'POST', body, duplex: 'half' } as RequestInit)

describe('양식 본문', () => {
  it('두 가지 양식 형식을 읽는다', async () => {
    const multipart = new FormData()
    multipart.set('password', '비밀 1&2')
    for (const body of [multipart, new URLSearchParams({ password: '비밀 1&2' })]) {
      expect((await readForm(post(body))).get('password')).toBe('비밀 1&2')
    }
  })

  it('한도를 넘으면 끝까지 읽지 않고 멈춘다', async () => {
    let sent = 0
    const endless = new ReadableStream({ pull(controller) { sent += 1024; controller.enqueue(new Uint8Array(1024)) } })
    await expect(readForm(post(endless))).rejects.toBeInstanceOf(FormTooLarge)
    expect(sent).toBeLessThan(MAX_FORM_BYTES * 2)
  })
})

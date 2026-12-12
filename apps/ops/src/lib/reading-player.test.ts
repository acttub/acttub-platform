/**
 * `src/pages/ops/reading-sessions.astro` 하단의 브라우저 인라인 <script>는
 * Astro 페이지 안에 있어 jsdom 없이는 일반적인 방법으로 렌더링해 테스트할 수 없다.
 *
 * 대신 이 파일은 (1) .astro 파일에서 실제 <script> 소스를 그대로 읽어 오고,
 * (2) devDependency로 이미 있는 `typescript`로 타입만 지워 순수 JS로 바꾼 뒤,
 * (3) 최소한의 가짜 DOM(document/window/fetch/DOMException)을 주입해 실행한다.
 *
 * 페이지 로직을 다시 베껴 쓰지 않고, 실제 소스가 바뀌면 이 테스트도 그 변경을
 * 그대로 반영해 검증하게 하기 위함이다. source 파일은 읽기만 하고 수정하지 않는다.
 */
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, join } from 'node:path'
import ts from 'typescript'
import { afterEach, describe, expect, it, vi } from 'vitest'

const here = dirname(fileURLToPath(import.meta.url))
const astroPath = join(here, '../pages/ops/reading-sessions.astro')

function extractPageScript(): string {
  const source = readFileSync(astroPath, 'utf8')
  const matches = [...source.matchAll(/<script>([\s\S]*?)<\/script>/g)]
  const last = matches.at(-1)
  if (!last) throw new Error('reading-sessions.astro에서 브라우저 <script> 블록을 찾지 못했습니다.')
  return last[1]
}

function transpile(source: string): string {
  return ts.transpileModule(source, {
    compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.None },
  }).outputText
}

const pendingTimers: ReturnType<typeof setTimeout>[] = []
type Listener = () => void

function makeNode(overrides: Record<string, unknown> = {}) {
  const listeners: Record<string, Listener[]> = {}
  return {
    ...overrides,
    addEventListener(event: string, handler: Listener) {
      ;(listeners[event] ??= []).push(handler)
    },
    dispatch(event: string) {
      ;(listeners[event] ?? []).slice().forEach(handler => handler())
    },
  } as any
}

function makeAudio() {
  let srcValue = ''
  const node = makeNode({
    paused: true,
    playImpl: () => Promise.resolve(),
    getAttribute(name: string) { return name === 'src' ? (srcValue || null) : null },
    removeAttribute(name: string) { if (name === 'src') srcValue = '' },
    load() {},
    play() { node.paused = false; return node.playImpl().catch((error: unknown) => { node.paused = true; throw error }) },
    pause() { node.paused = true; node.dispatch('pause') },
  })
  Object.defineProperty(node, 'src', {
    get: () => srcValue,
    set: (value: string) => { srcValue = value; node.currentSrc = value },
  })
  return node
}

function makeButton(dataset: Record<string, string> = {}) {
  return makeNode({ disabled: false, textContent: '', dataset })
}
function makeText() {
  return makeNode({ textContent: '' })
}
function makePlayer() {
  return makeNode({ hidden: true, scrollIntoView: () => {} })
}

function runPageScript(recordingButtons: any[], fetchImpl: typeof fetch) {
  const els: Record<string, any> = {
    '[data-reading-player]': makePlayer(),
    '[data-reading-audio]': makeAudio(),
    '[data-audio-title]': makeText(),
    '[data-audio-line]': makeText(),
    '[data-audio-state]': makeText(),
    '[data-audio-play]': makeButton(),
    '[data-audio-reissue]': makeButton(),
  }
  const document = {
    querySelector: (selector: string) => els[selector] ?? null,
    querySelectorAll: (selector: string) => (selector === '[data-recording-id]' ? recordingButtons : []),
  }
  const window = {
    setTimeout: (...args: Parameters<typeof setTimeout>) => { const timer = setTimeout(...args); pendingTimers.push(timer); return timer },
    clearTimeout: (...args: Parameters<typeof clearTimeout>) => clearTimeout(...args),
  }
  const code = transpile(extractPageScript())
  const run = new Function('document', 'window', 'fetch', 'DOMException', code)
  run(document, window, fetchImpl, DOMException)
  return els
}

describe('리딩 녹음 재생 버튼 흐름 (페이지 <script> 실제 소스 실행)', () => {
  afterEach(() => { pendingTimers.splice(0).forEach(timer => clearTimeout(timer)); vi.useRealTimers() })

  it('재생: 녹음 버튼을 클릭하면 재생 주소를 받아 오디오를 재생한다', async () => {
    const fetchImpl = vi.fn<typeof fetch>(async input => {
      expect(String(input)).toBe('/ops/reading-playback.json?id=rec-1')
      return Response.json({ playback_url: 'https://media.example.test/a.mp3', expires_in: 600 })
    })
    const button = makeButton({ recordingId: 'rec-1', lineLabel: '1번 줄 · 니나', lineText: '나는 갈매기예요.' })
    const els = runPageScript([button], fetchImpl)
    els['[data-reading-audio]'].playImpl = () => Promise.resolve()

    button.dispatch('click')
    await vi.waitFor(() => expect(els['[data-audio-state]'].textContent).toBe('음성을 재생하고 있습니다.'))

    expect(fetchImpl).toHaveBeenCalledTimes(1)
    const [, init] = fetchImpl.mock.calls[0]
    expect(init).toMatchObject({ credentials: 'same-origin', cache: 'no-store' })
    expect(els['[data-reading-audio]'].src).toBe('https://media.example.test/a.mp3')
    expect(els['[data-audio-play]'].disabled).toBe(false)
    expect(els['[data-audio-title]'].textContent).toBe('1번 줄 · 니나')
  })

  it('NotAllowedError: 자동 재생이 막히면 재생 버튼을 눌러야 한다는 안내로 바뀐다', async () => {
    const fetchImpl = vi.fn<typeof fetch>(async () => Response.json({ playback_url: 'https://media.example.test/b.mp3', expires_in: 600 }))
    const button = makeButton({ recordingId: 'rec-2' })
    const els = runPageScript([button], fetchImpl)
    els['[data-reading-audio]'].playImpl = () => Promise.reject(new DOMException('blocked', 'NotAllowedError'))

    button.dispatch('click')
    await vi.waitFor(() => expect(els['[data-audio-state]'].textContent).toBe('음성 재생 버튼을 눌러 주세요.'))
    expect(els['[data-audio-play]'].disabled).toBe(false)
    els['[data-reading-audio]'].playImpl = () => Promise.resolve()
    els['[data-audio-play]'].dispatch('click')
    await vi.waitFor(() => expect(els['[data-audio-state]'].textContent).toBe('음성을 재생하고 있습니다.'))
  })

  it('만료: 발급 10분 뒤 재생 주소가 만료되면 재생을 막고 재발급을 유도한다', async () => {
    vi.useFakeTimers()
    const fetchImpl = vi.fn<typeof fetch>(async () => Response.json({ playback_url: 'https://media.example.test/c.mp3', expires_in: 600 }))
    const button = makeButton({ recordingId: 'rec-3' })
    const els = runPageScript([button], fetchImpl)
    els['[data-reading-audio]'].playImpl = () => Promise.resolve()

    button.dispatch('click')
    await vi.advanceTimersByTimeAsync(0)
    expect(els['[data-audio-state]'].textContent).toBe('음성을 재생하고 있습니다.')

    await vi.advanceTimersByTimeAsync(600000)
    expect(els['[data-audio-state]'].textContent).toBe('재생 주소가 만료되었습니다. 다시 발급해 주세요.')
    expect(els['[data-audio-play]'].disabled).toBe(true)
    expect(els['[data-audio-reissue]'].disabled).toBe(false)
    expect(els['[data-audio-reissue]'].textContent).toBe('주소 재발급')
  })

  it('빠른선택: 다른 녹음을 빠르게 이어서 고르면 먼저 보낸 요청의 결과가 늦게 와도 무시한다', async () => {
    let resolveFirst: (value: Response) => void = () => {}
    const first = new Promise<Response>(resolve => { resolveFirst = resolve })
    const fetchImpl = vi.fn<typeof fetch>()
      .mockImplementationOnce(async () => first)
      .mockImplementationOnce(async () => Response.json({ playback_url: 'https://media.example.test/second.mp3', expires_in: 600 }))
    const buttonA = makeButton({ recordingId: 'rec-a', lineLabel: 'A줄' })
    const buttonB = makeButton({ recordingId: 'rec-b', lineLabel: 'B줄' })
    const els = runPageScript([buttonA, buttonB], fetchImpl)
    els['[data-reading-audio]'].playImpl = () => Promise.resolve()

    buttonA.dispatch('click')
    await Promise.resolve()
    buttonB.dispatch('click')
    await vi.waitFor(() => expect(els['[data-audio-state]'].textContent).toBe('음성을 재생하고 있습니다.'))
    expect(els['[data-audio-title]'].textContent).toBe('B줄')
    expect(els['[data-reading-audio]'].src).toBe('https://media.example.test/second.mp3')

    resolveFirst(Response.json({ playback_url: 'https://media.example.test/first.mp3', expires_in: 600 }))
    await new Promise(resolve => setTimeout(resolve, 20))
    expect(els['[data-reading-audio]'].src).toBe('https://media.example.test/second.mp3')
    expect(els['[data-audio-title]'].textContent).toBe('B줄')
  })
})

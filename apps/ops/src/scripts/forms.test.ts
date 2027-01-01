/** 챌린지, 공지, 광고를 적는 화면: 적는 대로 도움말과 미리보기가 바뀌고, 쓸 수 없는 것은 미리 막는다. */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AdForm from '../components/ui/AdForm.astro'
import PosterForm from '../components/ui/PosterForm.astro'
import NewChallenge from '../pages/ops/challenges/new.astro'
import { at, choose, draw, newWindow, pick, write } from '../test/screen'

const text = (name: string) => at(`[data-see="${name}"]`).textContent
const sent = () => [...new FormData(at<HTMLFormElement>('form'))].map(([name]) => name)
let answer: () => Response
beforeEach(() => {
  vi.useFakeTimers({ now: Date.parse('2026-12-25T05:20:00Z'), toFake: ['Date'] })
  vi.stubEnv('ACTTUB_ADMIN_TOKEN', 'token')
  vi.stubGlobal('fetch', vi.fn(async () => answer()))
  URL.createObjectURL = () => 'blob:picture'
  newWindow('/ops')
})
afterEach(() => { vi.useRealTimers(); vi.unstubAllEnvs(); vi.unstubAllGlobals(); vi.resetModules() })

describe('챌린지 열기', () => {
  const row = { id: '00112233-4455-6677-8899-aabbccddeeff', line: '그 차, 탈 수 있었어', work: '우산', origin: 'team', host_is_team: false, duration_days: 14, featured_on: '2026-12-29', starts_at: '2026-12-25T00:00:00Z', ends_at: '2027-01-08T00:00:00Z', state: 'active', moderation: 'visible', entries: 0, public_entries: 0, outside_entries: 0 }
  beforeEach(async () => {
    answer = () => Response.json({ challenges: [row], count: 1 })
    await draw(NewChallenge, { request: new Request('https://ops.example.com/ops/challenges/new') })
    await import('./challenge')
  })
  it('적은 대사를 공백을 줄여 세고, 200자를 넘으면 열지 못하게 한다', () => {
    write({ line: '  가  나\n다 ', work: '우산', character: '하린' })
    expect([at('#line-help').textContent, text('line'), text('work'), at<HTMLButtonElement>('.btn.main').disabled]).toEqual(['200자까지 · 지금 5자', '가 나 다', '우산 · 하린', false])
    write({ line: '가'.repeat(201) })
    expect([at('#line-help').className, at<HTMLButtonElement>('.btn.main').disabled]).toEqual(['wrong', true])
  })
  it('이미 다른 대사가 있는 날은 까닭을 적고 열지 못하게 한다', () => {
    write({ line: '가', featured_on: '2026-12-29' })
    expect(at('#day-help').textContent).toContain('이미 「그 차, 탈 수 있었어」')
    expect([at('[name=featured_on]').getAttribute('aria-invalid'), at<HTMLButtonElement>('.btn.main').disabled]).toEqual(['true', true])
    write({ featured_on: '2026-12-28' })
    expect([at('#day-help').className, text('kind'), at<HTMLButtonElement>('.btn.main').disabled]).toEqual(['help', '이번 주 대사', false])
  })
})

describe('공지 만들기', () => {
  beforeEach(async () => { await draw(PosterForm); await import('./poster') })
  it('고른 버튼에 맞는 칸만 보이고, 감춘 칸은 보내지 않는다', () => {
    expect(sent()).not.toContain('cta_label')
    choose('cta_action', 'url')
    expect([sent().includes('cta_target'), at<HTMLInputElement>('[name=cta_target]').placeholder]).toEqual([true, 'https://'])
    choose('cta_action', 'cloud_voice_enable')
    expect([sent().includes('cta_label'), sent().includes('cta_target'), text('button')]).toEqual([true, false, '고품질 목소리 켜기'])
  })
  it('쓰는 말은 하나만 고를 수 있다', () => {
    choose('locale', 'en')
    choose('locale', 'ko')
    expect(new FormData(at<HTMLFormElement>('form')).getAll('locale')).toEqual(['ko'])
  })
  it('올린 그림을 미리보기에 보이고, 올리지 못하면 까닭만 적는다', async () => {
    choose('picture', 'upload')
    answer = () => Response.json({ error: '그림을 저장소에 올리지 못했어요.' }, { status: 502 })
    pick('#poster-file')
    await vi.waitFor(() => expect(at('#file-help').textContent).toBe('그림을 저장소에 올리지 못했어요.'))
    expect([at('[data-see=art]').hidden, at<HTMLInputElement>('[name=image]').value]).toEqual([true, ''])
    answer = () => Response.json({ key: 'posters/a.png' })
    pick('#poster-file')
    await vi.waitFor(() => expect(at('[data-see=art]').hidden).toBe(false))
    expect([at<HTMLInputElement>('[name=image]').value, at('#file-help').textContent]).toEqual(['posters/a.png', '그림.png'])
  })
})

describe('광고 추가', () => {
  const slot = (key: string, size: string, label: string) => ({ key, size, label, fullScreen: false })
  const screen = (key: string) => at<HTMLInputElement>(`[value=${key}]`)
  beforeEach(async () => {
    await draw(AdForm, { props: { slots: [slot('home_top', 'BANNER', '홈 위'), slot('coaching_done', 'LARGE_BANNER', '코칭 끝')] } })
    await import('./ad')
  })
  it('직접 받은 광고는 그림을 올린 크기의 화면만 고를 수 있고, 그림을 빼면 고른 것도 풀린다', async () => {
    expect([screen('home_top').disabled, screen('coaching_done').disabled]).toEqual([true, true])
    answer = () => Response.json({ key: 'ads/banner/a.png' })
    pick('[data-size=BANNER] [type=file]')
    await vi.waitFor(() => expect(screen('home_top').disabled).toBe(false))
    expect(screen('coaching_done').disabled).toBe(true)
    screen('home_top').click()
    expect([text('where'), at('[data-see=art]').hidden]).toEqual([' · 홈 위', false])
    at('[data-size=BANNER] [data-clear]').click()
    expect([screen('home_top').checked, screen('home_top').disabled]).toEqual([false, true])
  })
  it('우리 앱 광고는 그림이 없어도 고를 수 있고, 적은 글이 미리보기에 보인다', () => {
    choose('kind', 'house')
    expect(screen('coaching_done').disabled).toBe(false)
    screen('coaching_done').click()
    const headline = [...document.querySelectorAll<HTMLInputElement>('[name=headline]')].find((input) => !input.disabled)!
    headline.value = '녹음을 더 오래'
    headline.dispatchEvent(new Event('input', { bubbles: true }))
    expect([text('title'), sent().includes('link_url')]).toEqual(['녹음을 더 오래', false])
  })
  it('받지 않는 그림은 보내지 않고 까닭을 적으며, 그동안 켤 수 없다', async () => {
    pick('[data-size=BANNER] [type=file]', { type: 'image/gif' })
    await vi.waitFor(() => expect(at('[data-size=BANNER] .wrong').hidden).toBe(false))
    expect([vi.mocked(fetch).mock.calls.length, at<HTMLButtonElement>('[data-main]').disabled]).toEqual([0, true])
  })
})

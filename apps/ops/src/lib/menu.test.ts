import { existsSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { opensHere } from './ads-host'
import { ADS_MENU, isHere, MENU } from './menu'

const items = MENU.flatMap((group) => group.items)
const page = (href: string) => new URL(`../pages${href === '/ops' ? '/ops/index' : href}.astro`, import.meta.url)

describe('메뉴', () => {
  it('모든 줄이 있는 화면을 연다', () => {
    for (const { href } of items) expect(existsSync(page(href)) || existsSync(new URL(`../pages${href}/index.astro`, import.meta.url)), href).toBe(true)
  })

  it('주소 하나에 한 줄만 켜진다. 상세와 묶인 화면에서도 그 줄이 켜진다', () => {
    const lit = (path: string) => items.filter((item) => isHere(item, path)).map((item) => item.label)
    expect(['/ops', '/ops/actors', '/ops/actors/7c21a0e1', '/ops/reading-sessions', '/ops/uploads', '/ops/app-ads'].map(lit)).toEqual([['오늘'], ['배우'], ['배우'], ['기록'], ['기록'], ['광고']])
  })

  it('광고 담당자 메뉴에는 그 주소에서 열리는 화면만 있다', () => {
    for (const { href } of ADS_MENU.flatMap((group) => group.items)) expect(opensHere(new URL(href, 'https://ad.acttub.com'))).toBe(true)
  })
})

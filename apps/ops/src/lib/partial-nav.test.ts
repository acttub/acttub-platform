import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { applyLinkChange, encodeScroll, formUrl, isPlainClick, isSamePageQuery, scrollToRestore } from './partial-nav'

const read = (file: string) => readFileSync(new URL(`../${file}`, import.meta.url), 'utf8')
const click = { button: 0, metaKey: false, ctrlKey: false, shiftKey: false, altKey: false, defaultPrevented: false }

describe('버튼을 눌러도 화면이 맨 위로 리셋되지 않는다', () => {
  it('같은 화면의 조건 바꾸기만 가로챈다', () => {
    const here = new URL('https://ops.acttub.com/ops/features?feedback_kind=all')
    expect(isSamePageQuery(new URL('https://ops.acttub.com/ops/features?feedback_kind=reading_rating#feedback'), here)).toBe(true)
    expect(isSamePageQuery(new URL('https://ops.acttub.com/ops/sessions?session=1'), here)).toBe(false)
    expect(isSamePageQuery(new URL('https://example.com/ops/features'), here)).toBe(false)
  })

  it('새 탭·수정키·다운로드 클릭은 브라우저에 맡긴다', () => {
    expect(isPlainClick(click, {})).toBe(true)
    expect(isPlainClick({ ...click, metaKey: true }, {})).toBe(false)
    expect(isPlainClick({ ...click, button: 1 }, {})).toBe(false)
    expect(isPlainClick(click, { target: '_blank' })).toBe(false)
    expect(isPlainClick(click, { hasDownload: true })).toBe(false)
    expect(isPlainClick({ ...click, defaultPrevented: true }, {})).toBe(false)
  })

  it('GET 폼 주소는 입력값으로 조건을 새로 만들고 #칸 을 지킨다', () => {
    const url = formUrl('/ops/features#feedback', 'https://ops.acttub.com/ops/features?old=1', [['feedback_kind', 'reading_rating'], ['feedback_team', '1']])
    expect(url.pathname).toBe('/ops/features')
    expect(url.search).toBe('?feedback_kind=reading_rating&feedback_team=1')
    expect(url.hash).toBe('#feedback')
    expect(formUrl('', 'https://ops.acttub.com/ops/uploads?a=1', [['limit', '50']]).href).toBe('https://ops.acttub.com/ops/uploads?limit=50')
  })

  it('저장한 스크롤은 같은 화면이고 #칸 이 없을 때만 되돌린다', () => {
    const raw = encodeScroll('/ops/uploads', 812.4)
    expect(scrollToRestore(raw, new URL('https://ops.acttub.com/ops/uploads?limit=50'))).toBe(812)
    expect(scrollToRestore(raw, new URL('https://ops.acttub.com/ops/uploads?limit=50#detail'))).toBeNull()
    expect(scrollToRestore(raw, new URL('https://ops.acttub.com/ops/sessions'))).toBeNull()
    expect(scrollToRestore('not json', new URL('https://ops.acttub.com/ops/uploads'))).toBeNull()
    expect(scrollToRestore(null, new URL('https://ops.acttub.com/ops/uploads'))).toBeNull()
  })

  it('칸 링크는 다른 칸이 바꾼 조건을 지우거나 되돌리지 않는다', () => {
    const current = new URL('https://ops.acttub.com/ops/users?g_metric=sessions')
    const stale = new URL('https://ops.acttub.com/ops/users?c_by=coaching#retention')
    expect(applyLinkChange(current, '', stale).search).toBe('?g_metric=sessions&c_by=coaching')
    const old = new URL('https://ops.acttub.com/ops/users?g_metric=actors&c_by=coaching#retention')
    expect(applyLinkChange(current, '?g_metric=actors', old).search).toBe('?g_metric=sessions&c_by=coaching')
    const dropped = new URL('https://ops.acttub.com/ops/users?g_metric=sessions')
    expect(applyLinkChange(new URL('https://ops.acttub.com/ops/users?g_metric=sessions&c_by=coaching'), '?g_metric=sessions&c_by=coaching', dropped).search).toBe('?g_metric=sessions')
  })

  it('칸만 바꾸는 카드와 공통 스크립트가 연결돼 있다', () => {
    expect(read('layouts/Admin.astro')).toContain("from '../lib/partial-nav'")
    expect(read('components/v2/GroupedTrend.astro')).toMatch(/id="grouped" data-partial/)
    expect(read('components/v2/CohortTable.astro')).toMatch(/id="retention" data-partial/)
    expect(read('components/v2/FeedbackDetails.astro')).toMatch(/id="feedback" data-partial/)
    expect(read('components/v2/ChartScript.astro')).toContain("addEventListener('ops:partial', bind)")
  })
})

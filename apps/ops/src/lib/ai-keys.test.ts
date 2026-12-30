import { describe, it, expect } from 'vitest'
import { deriveAiKeys, parseKeyFilters, keyUtc, environmentLabel, type KeyData, type KeyProvider, type KeyRow } from './ai-keys'
import { sumComplete } from './rows'
const row = (patch: Partial<KeyRow> = {}): KeyRow => ({ key_id: 'key-provider-id', key_name: 'acttub-prod-coach', project_id: 'project-id', environment: 'prod', feature: 'coach', requests: 0, input_tokens: 0, cached_input_tokens: 0, output_tokens: 0, cost_usd: 0, daily: [], ...patch })
const provider = (patch: Partial<KeyProvider> = {}): KeyProvider => ({ provider: 'openai', ok: true, usage_ok: true, costs_ok: true, inventory_ok: true, notes: [], rows: [row()], ...patch })
const data = (providers = [provider()]): KeyData => ({ schema_version: 1, as_of: '2026-10-15T08:00:00Z', start: '2026-10-09T00:00:00Z', end: '2026-10-15T08:00:00Z', timezone: 'UTC', providers })
const derive = (providers = [provider()], params = new URLSearchParams()) => deriveAiKeys({ sections: { ai_keys: { ok: true, data: data(providers) } } }, params, Date.parse('2026-10-15T08:10:00Z'))
describe('AI 키별 공급자 집계', () => {
  it('없는 섹션 및 읽기 실패는 미연결이며 0을 만들지 않는다', () => {
    for (const snapshot of [null, {}, { sections: {} }, { sections: { ai_keys: { ok: false, data: data() } } }]) {
      const view = deriveAiKeys(snapshot)
      expect(view.available).toBe(false)
      expect(view.providers[0].totals.requests).toBeNull()
    }
  })
  it('null과 실제 0을 구분하며 일부 확인값을 전체 합계로 둔갑시키지 않는다', () => {
    expect(sumComplete([0, 0])).toBe(0)
    expect(sumComplete([5, null])).toBeNull()
    const view = derive([provider({ rows: [row(), row({ requests: null, cost_usd: null })] })])
    expect(view.providers[0].totals.requests).toBeNull()
    expect(view.providers[0].totals.cost_usd).toBeNull()
    expect(view.providers[0].totals.input_tokens).toBe(0)
  })
  it('비용 부분 실패가 요청·토큰까지 지우지 않는다', () => {
    const item = derive([provider({ ok: false, costs_ok: false, rows: [row({ requests: 3, input_tokens: 42, cost_usd: 99 })] })]).providers[0]
    expect(item.state).toBe('partial')
    expect(item.totals.requests).toBe(3)
    expect(item.totals.input_tokens).toBe(42)
    expect(item.totals.cost_usd).toBeNull()
  })
  it('사용량 조회 실패가 정상 비용을 지우지 않는다', () => {
    const item = derive([provider({ ok: false, usage_ok: false, rows: [row({ requests: 8, cost_usd: 2 })] })]).providers[0]
    expect(item.totals.requests).toBeNull()
    expect(item.totals.cost_usd).toBe(2)
  })
  it('Gemini 비용·토큰은 값이 잘못 들어와도 미지원이다', () => {
    const item = derive([provider({ provider: 'gemini', costs_ok: true, rows: [row({ requests: 7, cost_usd: 4, input_tokens: 100 })] })]).providers[1]
    expect(item.totals.requests).toBe(7)
    expect(item.totals.cost_usd).toBeNull()
    expect(item.rows[0].input_tokens).toBeNull()
    expect(item.daily.every(day => day.cost_usd === null)).toBe(true)
  })
  it('Gemini 미연결·실패·정상 빈 상태를 구분한다', () => {
    expect(derive().providers[1].state).toBe('unconnected')
    expect(derive([provider({ provider: 'gemini', ok: false, usage_ok: false, costs_ok: false, inventory_ok: false, rows: [] })]).providers[1].state).toBe('failed')
    const item = derive([provider({ provider: 'gemini', costs_ok: false, rows: [] })]).providers[1]
    expect(item.state).toBe('empty')
    expect(item.totals.requests).toBe(0)
    expect(item.totals.cost_usd).toBeNull()
  })
  it('안전한 필터와 환경·기능 세그먼트를 만든다', () => {
    expect(parseKeyFilters(new URLSearchParams('provider=invalid&environment=__proto__'))).toEqual({ provider: 'all', environment: 'all' })
    const view = derive([provider({ rows: [row(), row({ environment: 'dev', feature: 'reading', requests: 3 })] })], new URLSearchParams('provider=openai&environment=dev'))
    expect(view.providers).toHaveLength(1)
    expect(view.providers[0].rows).toHaveLength(1)
    expect(view.providers[0].totals.requests).toBe(3)
    expect(view.providers[0].features[0].label).toBe('reading')
    expect(view.providers[0].environments[0].label).toBe('dev')
  })
  it('알려진 사용 기록 없는 키는 정상 0이며 누락 날짜도 0이다', () => {
    const view = derive()
    expect(view.providers[0].rows).toHaveLength(1)
    expect(view.providers[0].totals.requests).toBe(0)
    expect(view.providers[0].daily.map(day => day.requests)).toEqual(Array(7).fill(0))
  })
  it('사용량 있는 키의 누락 날짜는 미확인이다', () => {
    const item = derive([provider({ rows: [row({ requests: 2 })] })]).providers[0]
    expect(item.daily.every(day => day.requests === null)).toBe(true)
  })
  it('불완전한 목록의 빈 결과는 정상 0이 아니다', () => {
    const item = derive([provider({ ok: false, inventory_ok: false, rows: [] })]).providers[0]
    expect(item.state).toBe('partial')
    expect(item.totals.requests).toBeNull()
    expect(item.daily[0].requests).toBeNull()
  })
  it('최근 7개 UTC 날짜와 오래된 수집 시각을 유지한다', () => {
    const view = deriveAiKeys({ sections: { ai_keys: { ok: true, data: data() } } }, undefined, Date.parse('2026-10-16T12:00:00Z'))
    expect(view.stale).toBe(true)
    expect(view.asOf).toBe('2026-10-15T08:00:00Z')
    expect(view.dates).toEqual(['2026-10-09', '2026-10-10', '2026-10-11', '2026-10-12', '2026-10-13', '2026-10-14', '2026-10-15'])
  })
})

 describe('AI 키별 UI 보완 회귀', () => {
  it('안전한 수집기 오류와 안내를 공급자 카드 모델에 보존한다', () => {
    const openai = provider({ ok: false, error: 'OPENAI_ADMIN_KEY 미설정', notes: ['키별 비용 권한이 필요합니다.'] })
    const gemini = provider({ provider: 'gemini', notes: ['Cloud Monitoring은 최대 30분 지연됩니다.', 'credential_id와 키 ID 대응 미확인'] })
    const view = derive([openai, gemini])
    expect(view.providers[0].error).toBe('OPENAI_ADMIN_KEY 미설정')
    expect(view.providers[0].notes).toEqual(['키별 비용 권한이 필요합니다.'])
    expect(view.providers[1].notes).toEqual(gemini.notes)
    expect(derive().providers[0].error).toBeNull()
    expect(derive().providers[0].notes).toEqual([])
  })
  it('유한한 음수 비용 조정은 행·합계·일별·세그먼트에 보존한다', () => {
    const day = { date: '2026-10-09', requests: 0, input_tokens: 0, cached_input_tokens: 0, output_tokens: 0, cost_usd: -1.25 }
    const item = derive([provider({ rows: [row({ cost_usd: -1.25, daily: [day] }), row({ cost_usd: 0.25 })] })]).providers[0]
    expect(item.rows[0].cost_usd).toBe(-1.25)
    expect(item.totals.cost_usd).toBe(-1)
    expect(item.rows[0].daily[0].cost_usd).toBe(-1.25)
    expect(item.environments[0].totals.cost_usd).toBe(-1)
    expect(item.features[0].totals.cost_usd).toBe(-1)
  })
  it('음수 요청·토큰과 유한하지 않은 비용은 여전히 미확인이다', () => {
    const item = derive([provider({ rows: [row({ requests: -1, input_tokens: -2, cached_input_tokens: -3, output_tokens: -4, cost_usd: Infinity })] })]).providers[0]
    expect(item.rows[0].requests).toBeNull()
    expect(item.rows[0].input_tokens).toBeNull()
    expect(item.rows[0].cached_input_tokens).toBeNull()
    expect(item.rows[0].output_tokens).toBeNull()
    expect(item.rows[0].cost_usd).toBeNull()
  })
  it('비용 합계가 0이어도 일별 양수·음수 상쇄를 0으로 추정하지 않는다', () => {
    expect(derive().providers[0].daily[0].cost_usd).toBeNull()
  })
  it('UTC 오프셋을 실제 UTC로 바꾸며 +00:00을 중복 표시하지 않는다', () => {
    expect(keyUtc('2026-10-15T08:00:00+00:00')).toBe('2026-10-15 08:00:00 UTC')
    expect(keyUtc('2026-10-15T17:00:00+09:00')).toBe('2026-10-15 08:00:00 UTC')
    expect(keyUtc('invalid')).toBe('미확인')
    expect(keyUtc(null)).toBe('미확인')
  })
  it('환경을 한국어로 표시하며 잘못된 환경은 미분류로 표시한다', () => {
    expect(['prod', 'dev', 'local', 'shared', 'unknown'].map(environmentLabel)).toEqual(['운영(prod)', '개발(dev)', '로컬(local)', '공용(shared)', '미분류(unknown)'])
    expect(environmentLabel('invalid')).toBe('미분류(unknown)')
  })
  it('ACTTUB 키만 남기고 다른 키는 숨기되, 숨긴 키의 사용량은 알린다', () => {
    const item = derive([provider({ rows: [row(), row({ key_name: 'bitcoin', requests: 0, cost_usd: 0 }), row({ key_name: 'chatbot', requests: 4, cost_usd: 1 }), row({ key_name: 'dev key', environment: 'unknown', feature: '미분류' }), row({ key_name: 'acttub-prod-new-thing', environment: 'prod', feature: '새 기능' })] })]).providers[0]
    expect(item.rows.map(r => r.key_name)).toEqual(['acttub-prod-coach', 'dev key', 'acttub-prod-new-thing'])
    expect(item.hiddenCount).toBe(2)
    expect(item.hiddenUsed).toEqual(['chatbot'])
    expect(item.rows[0].where).toContain('운영 서버')
    expect(item.rows[1].environment).toBe('shared')
    expect(item.rows[2].where).toContain('새 기능')
    expect(item.totals.requests).toBe(0)
  })
})

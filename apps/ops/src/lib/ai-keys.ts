/** 공급자 집계만 사용한다. 결측을 0으로 만들거나 요청 비율로 비용을 배분하지 않는다. */
export const ENVIRONMENTS = ['prod', 'dev', 'local', 'shared', 'unknown'] as const
export type Environment = typeof ENVIRONMENTS[number]
export const ENVIRONMENT_LABELS: Record<Environment, string> = { prod: '운영(prod)', dev: '개발(dev)', local: '로컬(local)', shared: '공용(shared)', unknown: '미분류(unknown)' }
export const environmentLabel = (environment: string) => ENVIRONMENT_LABELS[environment as Environment] ?? ENVIRONMENT_LABELS.unknown
export const keyUtc = (at: string | null): string => {
  if (!at || !Number.isFinite(Date.parse(at))) return '미확인'
  return new Date(at).toISOString().slice(0, 19).replace('T', ' ') + ' UTC'
}
export type Provider = 'openai' | 'gemini'
export type Metric = 'requests' | 'input_tokens' | 'cached_input_tokens' | 'output_tokens' | 'cost_usd'
export type Metrics = Record<Metric, number | null>
export type Daily = Metrics & { date: string }
export type KeyRow = Metrics & { key_id: string; key_name: string; project_id: string; environment: Environment; feature: string; models: string[]; daily: Daily[]; where?: string }
export type KeyProvider = { provider: Provider; ok: boolean; error?: string; project_id?: string; usage_ok: boolean; costs_ok: boolean; inventory_ok: boolean; notes: string[]; rows: KeyRow[] }
export type KeyData = { schema_version: 1; as_of: string; start: string; end: string; timezone: 'UTC'; providers: KeyProvider[] }
export type Filters = { provider: Provider | 'all'; environment: Environment | 'all' }
/** ACTTUB 키만 보여 준다. 키마다 어디서 쓰는지 한 문장으로 설명한다. 같은 조직에 있는 다른 개인 프로젝트 키는 숨긴다. */
type KeyInfo = { where: string; environment?: Environment; feature?: string }
const LEGACY = { environment: 'shared' as Environment, feature: '키 분리 전 공용' }
const KEY_INFO: Record<Provider, Record<string, KeyInfo>> = {
  openai: {
    'acttub-prod-script-split': { where: '운영 서버(acttub.com)가 배우가 올린 대본을 장면·대사로 나눌 때 씁니다 · OpenAI acttub-prod 프로젝트' },
    'acttub-prod-memory': { where: '운영 서버가 연습이 끝난 뒤 배우별 기억(지난 연습 요약)을 갱신할 때 씁니다 · OpenAI acttub-prod 프로젝트' },
    'acttub-prod-coach': { where: '운영 서버의 OpenAI 코칭용 키로, 지금 코칭 대화는 Gemini 키를 써서 호출이 거의 없습니다 · OpenAI acttub-prod 프로젝트' },
    'acttub-prod-report': { where: '운영 서버의 OpenAI 코칭 노트용 키입니다 · OpenAI acttub-prod 프로젝트' },
    'acttub-dev-script-split': { where: '개발 서버(dev.acttub.com)가 대본을 장면·대사로 나눌 때 씁니다 · OpenAI acttub-dev 프로젝트' },
    'acttub-dev-memory': { where: '개발 서버가 배우별 기억을 갱신할 때 씁니다 · OpenAI acttub-dev 프로젝트' },
    'acttub-dev-coach': { where: '개발 서버의 OpenAI 코칭용 키입니다 · OpenAI acttub-dev 프로젝트' },
    'acttub-dev-report': { where: '개발 서버의 OpenAI 코칭 노트용 키입니다 · OpenAI acttub-dev 프로젝트' },
    'wooyoung-local-script-split-test': { where: '우영 맥에서 대본 나누기를 로컬로 시험할 때 쓰는 개인 키입니다 · OpenAI acttub-dev 프로젝트' },
    'acttub-server': { ...LEGACY, where: '10/14~10/15 기능별 키로 나누기 전까지 운영 서버가 OpenAI 호출 전체에 쓰던 키입니다 · OpenAI Default 프로젝트' },
    'dev key': { ...LEGACY, where: '10/13까지 운영 서버와 대본 나누기 대량 시험이 함께 쓰던 개인 키라 ACTTUB 외 용도가 섞였을 수 있습니다 · OpenAI Default 프로젝트' },
  },
  gemini: {
    'acttub-prod-coach': { where: '운영 서버(acttub.com)가 영상 코칭에서 코치 답변을 만들 때 씁니다 · Gemini tetst 프로젝트' },
    'acttub-prod-reading-tts': { where: '운영 서버가 리딩 연습에서 대사를 음성(TTS)으로 만들 때 씁니다 · Gemini tetst 프로젝트' },
    'acttub-prod-challenge-report': { where: '운영 서버가 챌린지 참여작 리포트를 만들 때 씁니다 · Gemini tetst 프로젝트' },
    'acttub-dev-coach': { where: '개발 서버(dev.acttub.com)가 영상 코칭 답변을 만들 때 씁니다 · Gemini tetst 프로젝트' },
    'acttub-dev-reading-tts': { where: '개발 서버가 리딩 음성(TTS)을 만들 때 씁니다 · Gemini tetst 프로젝트' },
    'acttub-dev-challenge-report': { where: '개발 서버가 챌린지 리포트를 만들 때 씁니다 · Gemini tetst 프로젝트' },
    'wooyoung-local-coach-replay': { where: '우영 맥에서 운영 코칭 대화를 다시 돌려 볼 때(코칭 재현) 씁니다 · Gemini tetst 프로젝트' },
    'wooyoung-local-prompt-lab': { where: '우영 맥의 코치 프롬프트 실험실에서 씁니다 · Gemini tetst 프로젝트' },
    'test': { ...LEGACY, where: '10/15 기능별 키로 나누기 전까지 운영·개발 서버와 로컬 시험이 함께 쓰던 공용 키로, 아직 일부 호출이 남아 있습니다 · Gemini tetst 프로젝트' },
  },
}
const SERVER_LABEL: Record<string, string> = { prod: '운영 서버(acttub.com)', dev: '개발 서버(dev.acttub.com)', local: '우영 맥(로컬)' }
/** 표에 없는 새 acttub-·wooyoung-local- 키도 ACTTUB로 보고 이름으로 설명을 만든다. 그 밖의 키는 null(숨김). */
export function acttubKeyInfo(provider: Provider, keyName: string, environment: string, feature: string): KeyInfo | null {
  const known = KEY_INFO[provider][keyName]
  if (known) return known
  if (!/^(acttub-|wooyoung-local-)/.test(keyName)) return null
  const place = SERVER_LABEL[environment] ?? '위치 미확인'
  return { where: `${place}에서 ${feature && feature !== 'unknown' && feature !== '미분류' ? feature : '용도 미확인'} 용도로 쓰는 키로, 설명이 아직 등록되지 않았습니다` }
}
const METRICS: Metric[] = ['requests', 'input_tokens', 'cached_input_tokens', 'output_tokens', 'cost_usd']
const number = (value: unknown, metric: Metric): number | null => typeof value === 'number' && Number.isFinite(value) && (metric === 'cost_usd' || value >= 0) ? value : null
export const sumKnown = (values: Array<number | null>): number | null => values.some(value => value === null) ? null : values.reduce<number>((sum, value) => sum + (value ?? 0), 0)
export function parseKeyFilters(params = new URLSearchParams()): Filters {
  const provider = params.get('provider')
  const environment = params.get('environment')
  return { provider: provider === 'openai' || provider === 'gemini' ? provider : 'all', environment: ENVIRONMENTS.includes(environment as Environment) ? environment as Environment : 'all' }
}
const supported = (provider: KeyProvider, metric: Metric) => provider.provider === 'gemini' ? metric === 'requests' && provider.usage_ok : metric === 'cost_usd' ? provider.costs_ok : provider.usage_ok
function normalizeRow(row: KeyRow, provider: KeyProvider): KeyRow {
  return { key_id: String(row.key_id ?? ''), key_name: String(row.key_name ?? ''), project_id: String(row.project_id ?? provider.project_id ?? ''), environment: ENVIRONMENTS.includes(row.environment) ? row.environment : 'unknown', feature: typeof row.feature === 'string' && row.feature ? row.feature : 'unknown', models: Array.isArray(row.models) ? row.models.filter(model => typeof model === 'string') : [], ...Object.fromEntries(METRICS.map(metric => [metric, supported(provider, metric) ? number(row[metric], metric) : null])) as Metrics, daily: Array.isArray(row.daily) ? row.daily.map(day => ({ date: day.date, ...Object.fromEntries(METRICS.map(metric => [metric, supported(provider, metric) ? number(day[metric], metric) : null])) as Metrics })) : [] }
}
function totals(rows: KeyRow[], provider: KeyProvider): Metrics {
  return Object.fromEntries(METRICS.map(metric => [metric, supported(provider, metric) && (rows.length > 0 || provider.inventory_ok) ? sumKnown(rows.map(row => row[metric])) : null])) as Metrics
}
export function deriveAiKeys(snapshot: { sections?: Record<string, any> } | null | undefined, params = new URLSearchParams(), now = Date.now()) {
  const filters = parseKeyFilters(params)
  const section = snapshot?.sections?.ai_keys
  const raw = section?.data as KeyData | undefined
  const valid = section?.ok === true && raw?.schema_version === 1 && raw.timezone === 'UTC' && Array.isArray(raw.providers) && Number.isFinite(Date.parse(raw.as_of)) && Number.isFinite(Date.parse(raw.start)) && Number.isFinite(Date.parse(raw.end))
  const data = valid ? raw! : null
  // 저장된 UTC 날짜를 따른다. 오래된 수집본을 오늘 날짜로 옮기지 않는다.
  const start = data ? Date.parse(data.start.slice(0, 10) + 'T00:00:00Z') : 0
  const dates = data ? Array.from({ length: 7 }, (_, i) => new Date(start + i * 86400000).toISOString().slice(0, 10)) : []
  const providers = (['openai', 'gemini'] as const).filter(name => filters.provider === 'all' || filters.provider === name).map(name => {
    const source = data?.providers.find(provider => provider.provider === name)
    const provider: KeyProvider = source ?? { provider: name, ok: false, usage_ok: false, costs_ok: false, inventory_ok: false, notes: [], rows: [] }
    const normalized = (Array.isArray(provider.rows) ? provider.rows : []).map(row => normalizeRow(row, provider))
    const allRows: KeyRow[] = []
    const hidden: KeyRow[] = []
    for (const row of normalized) {
      const info = acttubKeyInfo(name, row.key_name, row.environment, row.feature)
      if (!info) { hidden.push(row); continue }
      allRows.push({ ...row, environment: info.environment ?? row.environment, feature: info.feature ?? row.feature, where: info.where })
    }
    // 숨긴 키에 사용량이 있으면 조용히 버리지 않고 알린다.
    const hiddenUsed = hidden.filter(row => row.requests === null || row.requests > 0 || (row.cost_usd !== null && row.cost_usd !== 0)).map(row => row.key_name || '이름 없음')
    const rows = allRows.filter(row => filters.environment === 'all' || row.environment === filters.environment)
    const state = !source ? 'unconnected' : !provider.usage_ok && !provider.costs_ok && !provider.inventory_ok ? 'failed' : !provider.ok || !provider.usage_ok || !provider.inventory_ok || (name === 'openai' && !provider.costs_ok) ? 'partial' : allRows.length === 0 ? 'empty' : 'ready'
    const daily = dates.map(date => ({ date, ...Object.fromEntries(METRICS.map(metric => [metric, !supported(provider, metric) || (!rows.length && !provider.inventory_ok) ? null : sumKnown(rows.map(row => {
      const day = row.daily.find(day => day.date === date)
      // 요청·토큰 합계 0은 일별 0으로 표시한다. 비용은 양수·음수 상쇄가 가능하므로 추론하지 않는다.
      return day ? day[metric] : metric !== 'cost_usd' && row[metric] === 0 ? 0 : null
    }))])) as Metrics }))
    const segments = (field: 'environment' | 'feature') => [...new Set(rows.map(row => row[field]))].sort().map(label => ({ label, keys: rows.filter(row => row[field] === label).length, totals: totals(rows.filter(row => row[field] === label), provider) }))
    // error/notes는 수집기가 비밀값을 제거한 설명이다. UI에서도 HTML이 아닌 텍스트로 렌더링한다.
    const error = typeof provider.error === 'string' && provider.error.trim() ? provider.error : null
    const notes = Array.isArray(provider.notes) ? provider.notes.filter((note): note is string => typeof note === 'string' && !!note.trim()) : []
    return { provider: name, state, error, notes, hiddenCount: hidden.length, hiddenUsed, usageOk: provider.usage_ok, costsOk: provider.costs_ok, inventoryOk: provider.inventory_ok, rows, totals: totals(rows, provider), daily, environments: segments('environment'), features: segments('feature') }
  })
  return { available: !!data, filters, asOf: data?.as_of ?? null, start: data?.start ?? null, end: data?.end ?? null, stale: data ? now - Date.parse(data.as_of) > 90 * 60000 : false, dates, providers }
}
export const keyNumber = (value: number | null) => value === null ? '미확인' : value.toLocaleString('ko-KR')
export const keyUsd = (value: number | null) => value === null ? '미확인' : `$${value.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 4 })}`

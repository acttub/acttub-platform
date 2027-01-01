/** 키별 공급자 집계(`sections.ai_keys`). 공급자가 준 값만 쓴다. 결측을 0으로 만들거나 요청 비율로 비용을 배분하지 않는다. */
import { addDays } from './days'
import { pick } from './format'
import { list, sumComplete, text } from './rows'
import { num } from './snapshot'

const METRICS = ['requests', 'input_tokens', 'cached_input_tokens', 'output_tokens', 'cost_usd'] as const
type Metric = (typeof METRICS)[number]
type Metrics = Record<Metric, number | null>
type Provider = 'openai' | 'gemini'
type Environment = keyof typeof LABELS
/** 수집기가 보내는 모양. */
export type KeyRow = Metrics & { key_id: string; key_name: string; project_id: string; environment: Environment; feature: string; daily: (Metrics & { date: string })[] }
export type KeyProvider = {
  provider: Provider; ok: boolean; error?: string; project_id?: string; usage_ok: boolean; costs_ok: boolean; inventory_ok: boolean; notes: string[]; rows: KeyRow[]
}
export type KeyData = { schema_version: 1; as_of: string; start: string; end: string; timezone: 'UTC'; providers: KeyProvider[] }

const LABELS = { prod: '운영(prod)', dev: '개발(dev)', local: '로컬(local)', shared: '공용(shared)', unknown: '미분류(unknown)' }
export const ENVIRONMENTS = { all: '전체', ...LABELS }
export const PROVIDERS = { all: '전체', openai: 'OpenAI', gemini: 'Gemini' }
const environmentOf = (value: string) => (Object.hasOwn(LABELS, value) ? value as Environment : 'unknown')
export const environmentLabel = (value: string): string => LABELS[environmentOf(value)]
export const parseKeyFilters = (params = new URLSearchParams()) =>
  ({ provider: pick(params, 'provider', PROVIDERS, 'all'), environment: pick(params, 'environment', ENVIRONMENTS, 'all') })

export const keyUtc = (at: string | null): string =>
  (at && Number.isFinite(Date.parse(at)) ? `${new Date(at).toISOString().slice(0, 19).replace('T', ' ')} UTC` : '미확인')
export const keyNumber = (value: number | null) => (value === null ? '미확인' : value.toLocaleString('ko-KR'))
export const keyUsd = (value: number | null) => (value === null ? '미확인' : `$${value.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 4 })}`)

/** ACTTUB 키만 보여 준다. 공급자의 프로젝트마다 그 안의 키를 어디서 쓰는지 한 문장으로 적는다. */
const KEYS: Record<Provider, Record<string, Record<string, string>>> = {
  openai: {
    'acttub-prod': {
      'acttub-prod-script-split': '운영 서버(acttub.com)가 배우가 올린 대본을 장면·대사로 나눌 때 씁니다',
      'acttub-prod-memory': '운영 서버가 연습이 끝난 뒤 배우별 기억(지난 연습 요약)을 갱신할 때 씁니다',
      'acttub-prod-coach': '운영 서버의 OpenAI 코칭용 키로, 지금 코칭 대화는 Gemini 키를 써서 호출이 거의 없습니다',
      'acttub-prod-report': '운영 서버의 OpenAI 코칭 노트용 키입니다',
    },
    'acttub-dev': {
      'acttub-dev-script-split': '개발 서버(dev.acttub.com)가 대본을 장면·대사로 나눌 때 씁니다',
      'acttub-dev-memory': '개발 서버가 배우별 기억을 갱신할 때 씁니다',
      'acttub-dev-coach': '개발 서버의 OpenAI 코칭용 키입니다',
      'acttub-dev-report': '개발 서버의 OpenAI 코칭 노트용 키입니다',
      'wooyoung-local-script-split-test': '우영 맥에서 대본 나누기를 로컬로 시험할 때 쓰는 개인 키입니다',
    },
    Default: {
      'acttub-server': '10/14~10/15 기능별 키로 나누기 전까지 운영 서버가 OpenAI 호출 전체에 쓰던 키입니다',
      'dev key': '10/13까지 운영 서버와 대본 나누기 대량 시험이 함께 쓰던 개인 키라 ACTTUB 외 용도가 섞였을 수 있습니다',
    },
  },
  gemini: {
    tetst: {
      'acttub-prod-coach': '운영 서버(acttub.com)가 영상 코칭에서 코치 답변을 만들 때 씁니다',
      'acttub-prod-reading-tts': '운영 서버가 리딩 연습에서 대사를 음성(TTS)으로 만들 때 씁니다',
      'acttub-prod-challenge-report': '운영 서버가 챌린지 참여작 리포트를 만들 때 씁니다',
      'acttub-dev-coach': '개발 서버(dev.acttub.com)가 영상 코칭 답변을 만들 때 씁니다',
      'acttub-dev-reading-tts': '개발 서버가 리딩 음성(TTS)을 만들 때 씁니다',
      'acttub-dev-challenge-report': '개발 서버가 챌린지 리포트를 만들 때 씁니다',
      'wooyoung-local-coach-replay': '우영 맥에서 운영 코칭 대화를 다시 돌려 볼 때(코칭 재현) 씁니다',
      'wooyoung-local-prompt-lab': '우영 맥의 코치 프롬프트 실험실에서 씁니다',
      test: '10/15 기능별 키로 나누기 전까지 운영·개발 서버와 로컬 시험이 함께 쓰던 공용 키로, 아직 일부 호출이 남아 있습니다',
    },
  },
}
/** 기능별 키로 나누기 전에 함께 쓰던 키. 수집기가 적은 환경과 기능 대신 공용으로 묶는다. */
const SHARED = ['acttub-server', 'dev key', 'test']
const PLACES: Partial<Record<Environment, string>> = { prod: '운영 서버(acttub.com)', dev: '개발 서버(dev.acttub.com)', local: '우영 맥(로컬)' }

/** 표에 없는 새 acttub-·wooyoung-local- 키도 ACTTUB로 보고 이름으로 설명을 만든다. 그 밖의 키는 같은 조직의 다른 개인 키라 숨긴다(null). */
function keyInfo(provider: Provider, { key_name, environment, feature }: KeyRow): Partial<KeyRow> & { where: string } | null {
  const project = Object.keys(KEYS[provider]).find((name) => Object.hasOwn(KEYS[provider][name], key_name))
  if (project) {
    const where = `${KEYS[provider][project][key_name]} · ${PROVIDERS[provider]} ${project} 프로젝트`
    return { where, ...(SHARED.includes(key_name) && { environment: 'shared', feature: '키 분리 전 공용' }) }
  }
  if (!/^(acttub|wooyoung-local)-/.test(key_name)) return null
  const use = ['unknown', '미분류'].includes(feature) ? '용도 미확인' : feature
  return { where: `${PLACES[environment] ?? '위치 미확인'}에서 ${use} 용도로 쓰는 키로, 설명이 아직 등록되지 않았습니다` }
}

const metrics = (value: (metric: Metric) => number | null) => Object.fromEntries(METRICS.map((metric) => [metric, value(metric)])) as Metrics

export function deriveAiKeys(snapshot: { sections?: Record<string, any> } | null | undefined, params = new URLSearchParams(), now = Date.now()) {
  const filters = parseKeyFilters(params)
  const section = snapshot?.sections?.ai_keys
  const raw: KeyData | undefined = section?.ok === true ? section.data : undefined
  const valid = raw?.schema_version === 1 && raw.timezone === 'UTC' && Array.isArray(raw.providers) && [raw.as_of, raw.start, raw.end].every((at) => Number.isFinite(Date.parse(at)))
  const data = valid ? raw : null
  // 저장된 UTC 날짜를 따른다. 오래된 수집본을 오늘 날짜로 옮기지 않는다.
  const dates = data ? Array.from({ length: 7 }, (_, i) => addDays(data.start.slice(0, 10), i)) : []

  const providers = (['openai', 'gemini'] as const).filter((name) => ['all', name].includes(filters.provider)).map((name) => {
    const source = data?.providers.find((provider) => provider?.provider === name)
    const { usage_ok: usageOk = false, costs_ok: costsOk = false, inventory_ok: inventoryOk = false } = source ?? {}
    /** 이 공급자에게서 읽은 숫자인가. Gemini 는 키별 요청 수만 준다. */
    const supported = (metric: Metric) => (name === 'gemini' ? metric === 'requests' && usageOk : metric === 'cost_usd' ? costsOk : usageOk)
    const read = (row: Partial<Metrics>) => metrics((metric) => {
      const value = supported(metric) ? num(row[metric]) : null
      return value !== null && value < 0 && metric !== 'cost_usd' ? null : value
    })
    const totals = (rows: Metrics[]) => metrics((metric) => (supported(metric) && (rows.length > 0 || inventoryOk) ? sumComplete(rows.map((row) => row[metric])) : null))

    const keys = list(source?.rows).map((row) => {
      const key: KeyRow = {
        key_id: String(row.key_id ?? ''), key_name: String(row.key_name ?? ''), project_id: String(row.project_id ?? source?.project_id ?? ''),
        environment: environmentOf(String(row.environment)), feature: text(row.feature) ?? 'unknown',
        ...read(row), daily: list(row.daily).map((day) => ({ date: day.date, ...read(day) })),
      }
      return { key, info: keyInfo(name, key) }
    })
    const shown = keys.flatMap(({ key, info }) => (info ? [{ ...key, ...info }] : []))
    const hidden = keys.flatMap(({ key, info }) => (info ? [] : [key]))
    const rows = shown.filter((row) => ['all', row.environment].includes(filters.environment))
    const segments = (field: 'environment' | 'feature') => [...new Set(rows.map((row) => row[field]))].sort().map((label) => {
      const same = rows.filter((row) => row[field] === label)
      return { label, keys: same.length, totals: totals(same) }
    })
    return {
      provider: name,
      state: !source ? 'unconnected' as const
        : !usageOk && !costsOk && !inventoryOk ? 'failed' as const
        : !source.ok || !usageOk || !inventoryOk || (name === 'openai' && !costsOk) ? 'partial' as const
        : shown.length === 0 ? 'empty' as const : 'ready' as const,
      // 오류와 안내는 수집기가 비밀값을 제거한 설명이다.
      error: text(source?.error),
      notes: Array.isArray(source?.notes) ? source.notes.filter(text) : [],
      hiddenCount: hidden.length,
      // 숨긴 키에 사용량이 있으면 조용히 버리지 않고 알린다.
      hiddenUsed: hidden.filter((row) => row.requests !== 0 || row.cost_usd).map((row) => row.key_name || '이름 없음'),
      usageOk, costsOk, inventoryOk, rows, totals: totals(rows),
      daily: dates.map((date) => ({
        date,
        // 요청·토큰 합계 0은 일별 0으로 표시한다. 비용은 양수·음수 상쇄가 가능하므로 추론하지 않는다.
        ...totals(rows.map((row) => row.daily.find((day) => day.date === date) ?? metrics((metric) => (metric !== 'cost_usd' && row[metric] === 0 ? 0 : null)))),
      })),
      environments: segments('environment'),
      features: segments('feature'),
    }
  })
  return {
    available: data !== null, filters, asOf: data?.as_of ?? null, start: data?.start ?? null, end: data?.end ?? null,
    stale: data !== null && now - Date.parse(data.as_of) > 90 * 60_000, dates, providers,
  }
}

/** AI 비용 화면의 Gemini 출력 토큰 추정 비용. */
import { won, type Snapshot } from './ops-data'

/**
 * Gemini 유료 표준 단가 — **출력** 1M 토큰당 USD.
 * 출처: https://ai.google.dev/gemini-api/docs/pricing (2026-08-01 확인)
 *
 * Pro 계열은 프롬프트가 200k 를 넘으면 단가가 뛴다 — 상수 하나로는 늘 틀린다.
 * 그래서 아예 안 넣는다. 여기 없는 모델은 0원이 아니라 '단가 미등록'으로 뜬다.
 */
const GEMINI_OUTPUT_USD_PER_1M: Record<string, number> = {
  'gemini-3.6-flash': 7.5,
  'gemini-3.5-flash': 9,
  'gemini-3.5-flash-lite': 2.5,
  'gemini-2.5-flash': 2.5,
  'gemini-2.5-flash-lite': 0.4,
  'gemini-2.0-flash': 0.4,
  'gemini-2.0-flash-lite': 0.3,
}
/** 구글은 달러로 청구한다. 원은 감을 잡으려고 얹는 값이다. */
export const USD_KRW = 1443 // 2026-08-01 확인

/** 출력 토큰 → 원. 단가를 모르거나 토큰이 숫자가 아니면 null 이다 — 0원으로 뭉개지 않는다. */
function outputCost(model: unknown, tokens: unknown): number | null {
  const usd = GEMINI_OUTPUT_USD_PER_1M[String(model ?? '')]
  if (usd === undefined || typeof tokens !== 'number') return null
  return (tokens / 1_000_000) * usd * USD_KRW
}

/** "단가를 모른다"와 "값이 안 왔다"는 다른 일이다 — '—' 하나로 뭉치면 원인을 못 찾는다. */
export function costCell(model: unknown, tokens: unknown) {
  if (GEMINI_OUTPUT_USD_PER_1M[String(model ?? '')] === undefined) return '단가 미등록'
  const cost = outputCost(model, tokens)
  return cost === null ? '—' : won(cost)
}

/** 수집기가 준 모양을 믿지 않는다 — 여기서 터지면 화면 전체가 500 이 된다. */
export function deriveAiUsage(snapshot: Snapshot) {
  const section = snapshot.sections.ai_usage
  const rows: any[] = Array.isArray(section?.data?.series) ? section.data.series.filter(Boolean) : []
  const unpriced = rows.filter((row) => GEMINI_OUTPUT_USD_PER_1M[String(row.model ?? '')] === undefined)
  /** 값을 매긴 행이 없으면 '0원'이 아니라 모르는 것이고, 단가를 모르는 모델이 섞이면 '+' 로 더 크다고 알린다. */
  const total = (key: 'h24' | 'd7') => {
    const costs = rows.map((row) => outputCost(row.model, row[key])).filter((cost): cost is number => cost !== null)
    return costs.length ? won(costs.reduce((sum, cost) => sum + cost, 0)) + (unpriced.length ? '+' : '') : '—'
  }
  return { section, project: section?.data?.project ?? null, rows, unpriced, cost24: total('h24'), cost7d: total('d7') }
}

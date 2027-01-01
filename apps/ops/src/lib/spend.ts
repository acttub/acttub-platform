/** AI에 쓴 돈. Langfuse 가 남긴 호출마다의 값(부른 횟수와 요금표로 셈한 달러)을 더한다. */
import { addDays, DAY, daysBetween, kstDate } from './days'
import { langfuse, number, total } from './langfuse'
import { by, type Row } from './rows'

/** 1달러를 몇 원으로 셈하나. 2026-08-01 에 확인한 값이다. */
export const USD_KRW = 1443
/** 서버가 28일이 지난 기록을 날마다 지운다(apps/api 의 LangfuseRetentionScheduler). 오늘까지 28일이 온전히 남아 있다. */
export const keptFrom = (today: string): string => addDays(today, -27)

/** 서버가 적는 단계 이름(apps/api 의 LlmStep)을 하는 일로 묶는다. 모르는 단계는 이름 그대로 보인다. */
const JOBS: Record<string, string> = {
  observation: '영상 분석', transcription: '영상 분석', 'coach.turn': '코치의 물음', 'coach.route': '코치의 물음', 'coach.regeneration': '코치의 물음',
  'note.line': '연습 노트', report: '연습 노트', voice: '상대역 목소리', 'script.cast': '대본 나누기', 'script.cocreate': '대본 만들기',
  'memory.extraction': '기억할 것 고르기', 'challenge.moderation': '참여작 검사',
}
/** dev 와 운영이 한 프로젝트에 적는다(LANGFUSE_TRACING_ENVIRONMENT). 시험으로 부른 것은 뺀다. */
const LIVE = [{ column: 'environment', operator: 'none of', value: ['dev', 'local', 'test'], type: 'stringOptions' }]

type Span = { from: string; to: string }
export type Job = { name: string; won: number; calls: number }
export type Spend = {
  won: number
  calls: number
  failed: number
  jobs: Job[]
  /** 날마다 쓴 돈. 기록의 때를 읽지 못하면 null 이다. */
  daily: number[] | null
}

const midnight = (day: string) => Date.parse(`${day}T00:00:00+09:00`)
/** 「2026-12-25 05:00:00」처럼 시간대 없이 오는 때는 UTC 다. */
const hourOf = (value: unknown) => {
  const text = String(value ?? '').replace(' ', 'T')
  return Date.parse(/(Z|[+-]\d\d:?\d\d)$/.test(text) ? text : `${text}Z`)
}

export async function readSpend(spans: Span[], { now = Date.now(), fetchImpl = fetch }: { now?: number; fetchImpl?: typeof fetch } = {}) {
  return langfuse('metrics', fetchImpl, async (get) => {
    async function spend({ from, to }: Span): Promise<Spend> {
      const ask = async (fields: string[], more: object = {}): Promise<Row[]> => (await get({ query: JSON.stringify({
        view: 'observations', metrics: [{ measure: 'count', aggregation: 'count' }, { measure: 'totalCost', aggregation: 'sum' }], dimensions: fields.map((field) => ({ field })), filters: LIVE,
        fromTimestamp: new Date(midnight(from)).toISOString(), toTimestamp: new Date(Math.min(now, midnight(to) + DAY)).toISOString(), ...more,
      }) })).data
      // 하루 단위는 UTC 로 끊긴다. 시간마다 받아 우리 날짜로 모은다. 28일이면 672줄이다.
      const [steps, hours] = await Promise.all([ask(['name', 'level']), ask([], { timeDimension: { granularity: 'hour' }, config: { row_limit: 1000 } })])
      const won = (rows: Row[]) => total(rows, 'sum_totalCost') * USD_KRW
      const calls = (rows: Row[]) => total(rows, 'count_count')
      const daily = Array.from({ length: daysBetween(from, to) + 1 }, () => 0)
      let known = true
      for (const row of hours) {
        const day = kstDate(hourOf(row.time_dimension))
        const index = day ? daysBetween(from, day) : -1
        if (daily[index] === undefined) known = false
        else daily[index] += number(row.sum_totalCost) * USD_KRW
      }
      return {
        won: won(steps), calls: calls(steps), failed: calls(steps.filter((row) => row.level === 'ERROR')),
        jobs: [...Map.groupBy(steps, (row) => JOBS[String(row.name)] ?? String(row.name ?? '이름 없음'))].map(([name, rows]) => ({ name, won: won(rows), calls: calls(rows) }))
          .filter((job) => job.calls > 0).sort(by((job) => -job.won)),
        daily: known ? daily : null,
      }
    }
    return { spends: await Promise.all(spans.map(spend)) }
  })
}

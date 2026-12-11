import { env } from './env'

export type TeamActorsJson = { actors: { actor: string; who: string }[] }
export type AdvisorsJson = { advisors: { name: string; hashes: string[] }[] }

// 값이 없을 때 빈 목록으로 넘기지 않는다. 팀 제외가 조용히 꺼지면 팀 활동이 지표에 섞인다.
// 비우려면 `{"actors":[]}` 처럼 빈 배열을 적는다.
function readList(name: string, key: string): Record<string, unknown[]> {
  const raw = env(name)
  if (!raw) throw new Error(`${name} 환경변수가 없습니다.`)
  let parsed: any
  try {
    parsed = JSON.parse(raw)
  } catch {
    throw new Error(`${name} 환경변수가 JSON 이 아닙니다.`)
  }
  if (!Array.isArray(parsed?.[key])) throw new Error(`${name} 환경변수에 ${key} 배열이 없습니다.`)
  return parsed
}

export function teamActorsJson(): TeamActorsJson {
  return readList('OPS_TEAM_ACTORS', 'actors') as TeamActorsJson
}

export function advisorsJson(): AdvisorsJson {
  return readList('OPS_ADVISORS', 'advisors') as AdvisorsJson
}

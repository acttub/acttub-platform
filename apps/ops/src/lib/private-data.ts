import { z } from 'astro/zod'
import { AdminApiError } from './admin-api'
import { env } from './env'
import { alias } from './schema'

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

/** 팀 가명 8자리. 운영 API 에 빼 달라고 보낸다. 하나라도 틀리면 팀이 섞이지 않게 던진다. */
export function teamAliases(source: TeamActorsJson = teamActorsJson()): string[] {
  const actors = z.array(z.object({ actor: alias })).safeParse(source.actors)
  if (!actors.success) throw new AdminApiError('팀 제외 목록에 올바르지 않은 배우 가명이 있습니다.')
  return [...new Set(actors.data.map((row) => row.actor))]
}

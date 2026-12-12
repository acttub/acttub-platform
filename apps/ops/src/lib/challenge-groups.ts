/**
 * 참여작 목록을 챌린지별로 묶는다.
 * 묶음 순서는 「지금 있는 챌린지」 표와 같다(진행 중 → 예정 → 종료, 운영 API 순서 그대로).
 * 묶음 안의 참여작은 받은 순서(최신 등록순)를 그대로 둔다.
 */
import { createHash } from 'node:crypto'
import type { ChallengeListRow } from './challenge-list'

export type ChallengeGroup<T> = {
  /** 목록에서 찾은 챌린지. 목록에 없거나 목록을 못 읽었으면 null. */
  challenge: ChallengeListRow | null
  /** 화면에 보이는 짧은 챌린지 표식(ID 앞 8자 또는 영상 API 의 challenge_ref). */
  key: string
  rows: T[]
}

/** 영상 API 의 challenge_ref = left(md5(challenge_id), 8). 같은 식으로 목록 ID 를 바꾼다. */
export function challengeRefOf(id: string): string {
  return createHash('md5').update(id).digest('hex').slice(0, 8)
}

/**
 * @param keyOf 참여작에서 챌린지 표식을 꺼낸다.
 * @param challengeKeyOf 목록 챌린지에서 같은 형식의 표식을 만든다.
 */
export function groupByChallenge<T>(
  rows: T[],
  keyOf: (row: T) => string,
  challenges: ChallengeListRow[] | null | undefined,
  challengeKeyOf: (challenge: ChallengeListRow) => string,
): ChallengeGroup<T>[] {
  const byKey = new Map<string, T[]>()
  for (const row of rows) {
    const key = keyOf(row)
    const bucket = byKey.get(key)
    if (bucket) bucket.push(row)
    else byKey.set(key, [row])
  }
  const groups: ChallengeGroup<T>[] = []
  for (const challenge of challenges ?? []) {
    const key = challengeKeyOf(challenge)
    const bucket = byKey.get(key)
    if (!bucket) continue
    groups.push({ challenge, key, rows: bucket })
    byKey.delete(key)
  }
  // 목록에 없는 챌린지(삭제 등)는 맨 뒤에, 최근 참여작이 먼저 나온 순서로 둔다.
  for (const [key, bucket] of byKey) groups.push({ challenge: null, key, rows: bucket })
  return groups
}

/** 묶음 머리에 쓸 짧은 대사(첫 줄, 최대 40자). */
export function shortLine(line: string, max = 40): string {
  const first = line.trim().split(/\s*\n\s*/)[0] ?? ''
  return first.length > max ? `${first.slice(0, max)}…` : first
}

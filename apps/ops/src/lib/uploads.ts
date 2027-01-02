/**
 * 올렸지만 코칭이나 챌린지에 쓰이지 않은 영상. 원본은 ops-core 의 `upload_only_rows` 다.
 * 앱은 영상을 고르는 즉시 올리므로 그만둔 것인지 나중에 하려는 것인지는 알 수 없다.
 */
import type { Actor } from './actors'
import { DAY, daysBetween, kstDate } from './days'
import { at, by, list } from './rows'
import { FEATURES, type Use } from './uses'
import { spanWord } from './words'

export type UploadRow = { upload_intent_id: string; created_at: string; actor: string; is_team: boolean; platform: string; device: string | null; duration_ms: number | null }

/** 최근 것부터. 옛 응답이라 원장이 없으면 null 이다. */
export const readUploads = (core: Record<string, any> | null): UploadRow[] | null =>
  Array.isArray(core?.upload_only_rows) ? (list(core.upload_only_rows) as UploadRow[]).toSorted(by((row) => -at(row.created_at))) : null

/** 이 영상을 올린 뒤 처음으로 한 연습. */
const nextUse = (row: UploadRow, uses: Use[]) => uses.findLast((use) => at(use.created_at) > at(row.created_at))
/** 「같은 날 리딩」 「사흘 뒤 다른 영상으로 코칭」 「아무것도 하지 않음」. */
export function whatNext(row: UploadRow, { uses }: Pick<Actor, 'uses'>): string {
  const use = nextUse(row, uses)
  if (!use) return '아무것도 하지 않음'
  const days = daysBetween(kstDate(row.created_at)!, kstDate(use.created_at)!)
  return `${days ? `${spanWord(days * DAY)} 뒤` : '같은 날'} ${use.feature === 'coaching' ? '따로 코칭' : FEATURES[use.feature]}`
}

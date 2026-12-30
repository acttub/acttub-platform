/** 기능별 사용(SOMA-570). 운영 API ops-core 의 `features` 이고 전부 팀 제외 값이다. */
import { z } from 'astro/zod'
import { count } from './format'
import { dataOf, num, pct, type SnapshotLike } from './snapshot'

/** 비공개 참여작 수. 운영 API 가 직접 주지 않으면 전체에서 공개를 뺀다. 못 구하면 null 이다(0 은 「비공개 없음」으로 읽힌다). */
export function privateEntryCount(entries: any): number | null {
  const [total, open, hidden] = [entries?.total, entries?.public, entries?.private].map(num)
  return hidden ?? (total === null || open === null ? null : Math.max(0, total - open))
}

const text = z.preprocess((value) => value ?? '', z.coerce.string())
const amount = z.number().catch(0)
const entry = z.object({
  entry_id: text, challenge_id: text, challenge_origin: text, actor: text, visibility: text, status: text, created_at: text,
  has_video: z.boolean().catch(false), views: amount, likes: amount, comments: amount, ai_report: z.string().nullable().catch(null),
})
const entries = z.array(entry.nullable().catch(null)).nullable().catch(null)

/** 참여작별 목록(SOMA-578). 배열이 아니면(배포 전이거나 백업을 읽은 때) null 이라 「아직 안 옴」과 「0건」이 갈린다. */
export const recentChallengeEntries = (list: unknown) => entries.parse(list)?.filter((row) => row !== null) ?? null

type Part = Record<string, any>
/** 운영 API 가 준 묶음에 계산한 값을 더하고, 일별 값은 최근 30일만 남긴다. */
const part = <T>(data: Part, computed: T): Part & T & { daily: any[] } =>
  ({ ...data, ...computed, daily: Array.isArray(data.daily) ? data.daily.slice(-30) : [] })
/** 몇 분의 몇(%). 안 온 값은 0 으로 센다. */
const share = (some: unknown, ...all: unknown[]) => pct(num(some) ?? 0, all.reduce<number>((sum, value) => sum + (num(value) ?? 0), 0))

/** 화면 모델. 아직 안 온 칸은 비어 있어 화면에 「—」로 보이고, `features` 가 없으면(배포 전이거나 백업을 읽은 때) null 이다. */
export function deriveFeatures(snapshot: SnapshotLike) {
  const features = dataOf(snapshot, 'core')?.features
  if (!features || typeof features !== 'object') return null
  const [reading, challenges, feedback, community, accounts] =
    ['reading', 'challenges', 'feedback', 'community', 'accounts'].map((name): Part => features[name] ?? {})
  const { sessions, recordings } = reading
  const { ratings, exit_survey: survey } = feedback
  return {
    reading: part(reading, {
      completionRate: share(sessions?.completed, sessions?.completed, sessions?.stopped),
      quizShare: share(sessions?.quiz, sessions?.total),
      recordShare: share(sessions?.recorded, sessions?.total),
      matchRate: share(recordings?.matched, recordings?.matched, recordings?.unmatched),
    }),
    challenges: part(challenges, {
      privateEntries: privateEntryCount(challenges.entries),
      recentEntries: recentChallengeEntries(challenges.recent_entries),
    }),
    feedback: part(feedback, {
      helpfulRate: share(ratings?.helpful, ratings?.helpful, ratings?.not_helpful),
      answeredRate: share(survey?.answered, survey?.total),
    }),
    community,
    accounts,
  }
}

/** 단위를 붙인 숫자. 없으면 「—」만. */
export const withUnit = (value: unknown, unit: string) => (num(value) === null ? '—' : `${count(value)}${unit}`)

/** 글에 끼운 숫자를 화면에 쓰는 모양으로 적는다. 없는 숫자는 「—」다: counted`배우 ${users}명` */
export const counted = (text: TemplateStringsArray, ...values: unknown[]) => String.raw({ raw: text }, ...values.map(count))

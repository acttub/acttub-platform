/** 배우 한 사람이 한 것을 시간 순서로: 연습, 올리기만 한 영상, 남긴 의견. 회원이 쓴 글이 있어 볼 때만 받는다. */
import type { Actor, Book } from './actors'
import { kstDate } from './days'
import { feedbackHref, feedbackTitle, readFeedback } from './feedback'
import { paged } from './paging'
import { idOf, readDetails, useHref } from './records'
import { at, by } from './rows'
import { load } from './schema'
import { readUploads } from './uploads'
import { clock, dateWord, dayWord, weekday } from './words'

export const KINDS = { all: '모두', reading: '리딩', coaching: '코칭', challenge: '챌린지', upload: '올리기만 한 영상', feedback: '의견' }
export type Kind = keyof typeof KINDS
const ICONS = { reading: 'book', coaching: 'video', challenge: 'slate', upload: 'video', feedback: 'comment' }

export type Line = { icon: string; title: string; note: string; at: string; href: string | null }

export const uploadsOf = (core: Record<string, any> | null, code: string) => readUploads(core)?.filter((row) => row.actor.slice(-8) === code) ?? []

export async function readHistory({ core }: Pick<Book, 'core'>, actor: Actor, kind: Kind, params: URLSearchParams) {
  const wants = (each: Kind) => kind === 'all' || kind === each
  const said = wants('feedback') ? await load(() => readFeedback(actor.team), '의견을 읽지 못했어요.') : null
  const all = [
    ...actor.uses.filter((use) => wants(use.feature)).map((use) => ({ kind: use.feature, at: use.created_at, use })),
    ...(wants('upload') ? uploadsOf(core, actor.code) : []).map((row) => ({ kind: 'upload' as const, at: row.created_at, row })),
    ...(said?.data?.items ?? []).filter((item) => item.actor.slice(-8) === actor.code && item.status !== 'dismissed').map((item) => ({ kind: 'feedback' as const, at: item.created_at, item })),
  ].sort(by((each) => -at(each.at)))
  const { rows, ...page } = paged(all, params)
  const details = await readDetails(rows.flatMap((each) => ('use' in each ? [each.use] : [])), core, { challenges: true })
  const lines = rows.map((each): Line => {
    const base = { icon: ICONS[each.kind], at: each.at }
    if ('use' in each) return { ...base, title: details.headline(each.use), note: details.note(each.use), href: useHref(each.use) }
    if ('row' in each) return { ...base, title: '올리기만 한 영상', note: [each.row.duration_ms !== null && clock(each.row.duration_ms), '코칭으로 이어지지 않음'].filter(Boolean).join(' · '), href: `/ops/uploads/${each.row.upload_intent_id}` }
    return { ...base, title: `의견 · ${feedbackTitle(each.item)}`, note: each.item.body ? `「${each.item.body.replace(/\s+/g, ' ').trim()}」` : '적은 말은 없어요', href: feedbackHref(each.item) }
  })
  // 공개한 참여작 수는 서버가 최근 100개만 주므로 이 배우의 참여작이 모두 그 안에 있을 때만 안다.
  const entries = actor.uses.filter((use) => use.feature === 'challenge').map((use) => details.entry.get(idOf(use)))
  return {
    page, sayError: said?.error ?? null, openEntries: entries.length && entries.every(Boolean) ? entries.filter((row) => row!.visibility === 'public').length : null,
    days: [...Map.groupBy(lines, (line) => kstDate(line.at)!)].map(([day, lines]) => ({ day, lines })),
  }
}

/** 「오늘」 「어제」 「12월 24일 목요일」. */
export function dayTitle(day: string, now = Date.now()): string {
  const word = dateWord(`${day}T00:00:00+09:00`, now)
  return word === dayWord(day, kstDate(now)!) ? `${word} ${weekday(day)}요일` : word
}

import { expect, it } from 'vitest'
import type { FeedbackItem } from './feedback'
import { fromApp, fromStores, liked, newestFirst, shows, starAverage } from './opinions'

const item = (kind: FeedbackItem['kind'], more: object = {}) => ({ id: 'f1', kind, actor: '배우 aaaaaaaa', rating: null, body: null, status: 'submitted', created_at: '2026-12-20T00:00:00Z', ...more }) as FeedbackItem
const review = (rating: number, more: object = {}) => ({ id: 'r', rating, title: null, text: '글', author: null, createdAt: '2026-12-21T00:00:00Z', ...more })
const store = (name: 'app_store' | 'google_play', reviews: object[], more: object = {}) => ({ store: name, status: 'ok', reviews, ratingSummary: { average: 5, ratingCount: 1 }, ...more }) as never

it('앱에서 남긴 것과 스토어 글을 한 모양으로 맞춰 새것부터 늘어놓는다', () => {
  const rows = newestFirst([...fromApp([item('note_rating', { rating: 'helpful', body: ' 좋아요 ' }), item('exit_survey', { status: 'dismissed' })]), ...fromStores([store('google_play', [review(3)])])])
  expect(rows.map((row) => [row.where, row.icon, row.words, row.stars, row.actor, row.bad])).toEqual([['Play 스토어', 'star', '글', '별 셋', null, true], ['연습 노트', 'thumb-up', '좋아요', null, 'aaaaaaaa', false]])
})

it('고른 것만 남긴다', () => {
  const rows = [...fromApp([item('note_rating', { rating: 'not_helpful' }), item('reading_rating', { rating: 'good', body: '말' })]), ...fromStores([store('app_store', [review(5)])])]
  const left = (show: Parameters<typeof shows>[0]) => rows.filter(shows(show)).map((row) => row.from)
  expect([left('all'), left('words'), left('note'), left('bad'), left('store')]).toEqual([['note', 'reading', 'store'], ['reading', 'store'], ['note'], ['note'], ['store']])
})

it('같은 사람이 여러 번 남겼으면 마지막 것만 센다', () => {
  const rows = fromApp([item('note_rating', { rating: 'helpful', created_at: '2026-12-22T00:00:00Z' }), item('note_rating', { rating: 'not_helpful' }), item('note_rating', { rating: 'not_helpful', actor: '배우 bbbbbbbb' })])
  expect(liked(rows, 'note')).toEqual({ all: 2, good: 1 })
  expect(liked(rows, 'reading')).toEqual({ all: 0, good: 0 })
})

it('별점은 평가한 사람 수만큼 무겁게 더하고, 한 곳이라도 못 읽으면 모르는 것이다', () => {
  const play = store('google_play', [], { ratingSummary: { average: 4, ratingCount: 3 } })
  expect(starAverage([store('app_store', []), play])).toBe(4.25)
  expect(starAverage([store('app_store', [], { ratingSummary: { average: null, ratingCount: 0 } }), play])).toBe(4)
  expect(starAverage([store('app_store', [], { status: 'error' }), play])).toBeNull()
})

/** 「더 거르기」에서 고르는 동안 몇 개가 나오는지. */
import type { APIRoute } from 'astro'
import { readActors } from '../../lib/actors'
import { coachFilters, coachRows, filterCoaching } from '../../lib/coach-list'

export const GET: APIRoute = async ({ url }) => {
  const book = await readActors()
  return Response.json({ total: filterCoaching(coachRows(book), coachFilters(url.searchParams), (actor) => book.who(actor).advisor).length })
}

/** 찾는 칸 아래에 붙는 후보. 치는 동안 묻는다. */
import type { APIRoute } from 'astro'
import { candidateNote, findActors, readActors } from '../../lib/actors'

const SHOWN = 6
export const GET: APIRoute = async ({ url }) => {
  const query = (url.searchParams.get('q') ?? '').trim().slice(0, 40)
  if (!query) return Response.json({ actors: [], total: 0 })
  const { actors, team } = await readActors()
  if (!actors) return Response.json({ error: '배우를 찾지 못했어요. 잠시 뒤에 다시 해 주세요.' }, { status: 502 })
  const found = findActors([...actors, ...team], query)
  return Response.json({ actors: found.slice(0, SHOWN).map((actor) => ({ code: actor.code, name: actor.label, note: candidateNote(actor) })), total: found.length })
}

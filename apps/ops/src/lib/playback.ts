/**
 * 영상·녹음 한 편의 재생 주소. 누를 때마다 운영 API 에서 10분짜리 서명 주소를 받고 어디에도 저장하지 않는다.
 * 팀 계정과 파기된 자료는 운영 API 가 404 로 답한다.
 */
import type { APIRoute } from 'astro'
import { z } from 'astro/zod'
import { teamAliases } from './private-data'
import { adminRead, id, load } from './schema'

const KINDS = {
  'challenge-video': {
    path: 'challenge-videos', subject: '챌린지 영상',
    missing: '이 영상을 찾지 못했어요. 지워졌거나 팀 계정의 것이에요.',
  },
  reading: {
    path: 'reading-recordings', subject: '녹음',
    missing: '이 녹음을 찾지 못했어요. 지워졌거나 팀 계정의 것이에요.',
  },
  upload: {
    path: 'upload-only-videos', subject: '영상',
    missing: '이 영상을 볼 수 없어요. 배우가 지웠거나, 그새 코칭이나 챌린지에 쓰였거나, 팀 계정의 것이에요.',
  },
}
const signedUrl = z.url({ protocol: /^https$/ }).max(8192).refine((value) => !new URL(value).username && !new URL(value).password)
const playback = z.object({ playback_url: signedUrl, expires_in: z.literal(600) })

export const GET: APIRoute = async ({ params, url }) => {
  const kind = KINDS[params.kind as keyof typeof KINDS]
  if (!kind) return new Response(null, { status: 404 })
  const target = id.safeParse(url.searchParams.get('id'))
  if (!target.success) return Response.json({ error: '주소가 맞지 않아요.' }, { status: 400 })
  const { data, error } = await load(() => adminRead(`/${kind.path}/${target.data}/playback`, playback, {
    subject: kind.subject, query: { exclude_actors: teamAliases() }, messages: { 404: kind.missing },
  }), `${kind.subject} 주소를 받지 못했어요.`)
  return data ? Response.json(data) : Response.json({ error }, { status: 502 })
}

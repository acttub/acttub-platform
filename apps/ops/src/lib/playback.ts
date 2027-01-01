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
    path: 'challenge-videos', subject: '챌린지 영상 재생 주소', what: '영상', failure: '챌린지 영상 요청을 처리하지 못했습니다.',
    missing: '영상을 찾을 수 없거나 조회 대상에서 제외된 참여작입니다.',
  },
  reading: {
    path: 'reading-recordings', subject: '리딩', what: '녹음', failure: '리딩 요청을 처리하지 못했습니다.',
    missing: '리딩 자료를 찾을 수 없거나 조회 대상에서 제외되었습니다.',
  },
  upload: {
    path: 'upload-only-videos', subject: '영상 재생 주소', what: '영상', failure: '영상 요청을 처리하지 못했습니다.',
    missing: '재생할 수 없는 영상입니다. 배우가 보관함에서 지웠거나, 그새 연습·챌린지에 쓰였거나, 파기됐거나, 팀 계정입니다.',
  },
}
const signedUrl = z.url({ protocol: /^https$/ }).max(8192).refine((value) => !new URL(value).username && !new URL(value).password)
const playback = z.object({ playback_url: signedUrl, expires_in: z.literal(600) })

export const GET: APIRoute = async ({ params, url }) => {
  const kind = KINDS[params.kind as keyof typeof KINDS]
  if (!kind) return new Response(null, { status: 404 })
  const target = id.safeParse(url.searchParams.get('id'))
  if (!target.success) return Response.json({ error: `올바르지 않은 ${kind.what} 요청입니다.` }, { status: 400 })
  const { data, error } = await load(() => adminRead(`/${kind.path}/${target.data}/playback`, playback, {
    subject: kind.subject, query: { exclude_actors: teamAliases() }, messages: { 404: kind.missing },
  }), kind.failure)
  return data ? Response.json(data) : Response.json({ error }, { status: 502 })
}

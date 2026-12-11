import { isLoggedIn } from './admin-auth'
import { readingErrorMessage, isReadingId, readReadingPlayback, type ReadingPlayback } from './reading-records'

const headers = {
  'Cache-Control': 'private, no-store',
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'X-Robots-Tag': 'noindex, nofollow',
}

type Dependencies = {
  authenticate?: (request: Request) => Promise<boolean>
  readPlayback?: (id: string) => Promise<ReadingPlayback>
}

/** 인증을 통과한 요청만 운영 API 호출 단계로 넘긴다. */
export function createReadingPlaybackHandler(dependencies: Dependencies = {}) {
  const authenticate = dependencies.authenticate ?? isLoggedIn
  const readPlayback = dependencies.readPlayback ?? readReadingPlayback

  return async (request: Request, url = new URL(request.url)): Promise<Response> => {
    if (!(await authenticate(request))) {
      return Response.json({ error: '로그인이 필요합니다.' }, { status: 401, headers })
    }

    const id = url.searchParams.get('id')
    if (!isReadingId(id)) {
      return Response.json({ error: '올바르지 않은 녹음 요청입니다.' }, { status: 400, headers })
    }

    try {
      const playback = await readPlayback(id)
      return Response.json(playback, { headers })
    } catch (error) {
      return Response.json({ error: readingErrorMessage(error) }, { status: 502, headers })
    }
  }
}

export const handleReadingPlayback = createReadingPlaybackHandler()

import type { APIRoute } from 'astro'
import { handleChallengeVideoPlayback } from '../../lib/challenge-video-playback-route'

export const prerender = false

export const GET: APIRoute = async ({ request, url }) => handleChallengeVideoPlayback(request, url)

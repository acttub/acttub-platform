import type { APIRoute } from 'astro'
import { handleReadingPlayback } from '../../lib/reading-playback-route'
export const prerender = false
export const GET: APIRoute = async ({ request, url }) => handleReadingPlayback(request, url)

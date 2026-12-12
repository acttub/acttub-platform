import type { APIRoute } from 'astro'
import { createUploadPlaybackHandler } from '../../lib/upload-playback'

export const prerender = false

const handle = createUploadPlaybackHandler()

export const GET: APIRoute = async ({ request, url }) => handle(request, url)

import type { APIRoute } from 'astro'
import { handleAppAdImage } from '../../lib/app-ads-route'

export const POST: APIRoute = async ({ request, url }) => handleAppAdImage(request, url)

import type { APIRoute } from 'astro'
import { handleAppAds } from '../../lib/app-ads-route'

export const prerender = false

export const GET: APIRoute = async ({ request, url }) => handleAppAds(request, url)
export const POST: APIRoute = async ({ request, url }) => handleAppAds(request, url)

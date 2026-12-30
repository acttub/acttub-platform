import type { APIRoute } from 'astro'
import { handleBlog } from '../../lib/blog-route'

export const GET: APIRoute = async ({ request, url }) => handleBlog(request, url)
export const POST: APIRoute = async ({ request, url }) => handleBlog(request, url)

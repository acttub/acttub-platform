import type { APIRoute } from 'astro'
import { handleBlogImage } from '../../lib/blog-route'

export const POST: APIRoute = async ({ request, url }) => handleBlogImage(request, url)

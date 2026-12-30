/**
 * 앱 광고와 블로그가 함께 쓰는 것: 운영 API 를 부르는 말투, 화면이 보낸 값의 검사, 주소가 요청을 받는 순서.
 * 로그인은 그 앞에서 문(gate.ts)이 본다.
 */
import type { APIContext, APIRoute } from 'astro'
import type { z } from 'astro/zod'
import { AdminApiError, adminErrorMessage, type AdminOptions } from './admin-api'
import { IMAGE_ERRORS, IMAGE_TYPES, MAX_IMAGE_BYTES } from './images'
import { adminRead } from './schema'

export const api = (subject: string, messages: Record<string, string>) => <T>(path: string, shape: z.ZodType<T>, options: Partial<AdminOptions> = {}) =>
  adminRead(path, shape, {
    subject, invalid: '운영 API 응답 형식이 달라졌습니다.', ...options,
    messages: { ...IMAGE_ERRORS, ...messages, ...options.messages },
  })

/** 운영 API 를 부르기 전에 우리가 거절한 요청. 적은 상태 그대로 답한다. */
class Refused extends AdminApiError {}
export function refuse(status: number, message: string): never {
  throw new Refused(message, status)
}
// 요청 형식(400)과 달리 입력값은 화면에서 고칠 수 있게 첫 안내만 보낸다.
// JSON 배열도 기존처럼 각 칸이 비어 있는 양식으로 본다.
export function parseForm<T>(shape: z.ZodType<T>, value: unknown): T {
  const parsed = shape.safeParse(Array.isArray(value) ? {} : value)
  return parsed.success ? parsed.data : refuse(422, parsed.error.issues[0].message)
}
export function need<T>(shape: z.ZodType<T>, value: unknown, message: string): T {
  const parsed = shape.safeParse(value)
  return parsed.success ? parsed.data : refuse(400, message)
}

export const route = (subject: string, run: (context: APIContext) => unknown): APIRoute => async (context) => {
  const { request, url } = context
  try {
    // 쿠키가 SameSite=Strict 라 한 번 더 확인하는 정도다.
    const origin = request.headers.get('origin')
    if (request.method === 'POST' && origin && origin !== url.origin) refuse(403, '같은 사이트에서만 보낼 수 있습니다.')
    return Response.json(await run(context))
  } catch (error) {
    const failed = error instanceof AdminApiError ? error.status : null
    const status = error instanceof Refused ? error.status! : failed === 409 || failed === 422 ? 422 : 502
    return Response.json({ error: adminErrorMessage(error, `${subject} 요청을 처리하지 못했습니다.`) }, { status })
  }
}

export async function readJson(request: Request): Promise<Record<string, unknown>> {
  const body = await request.json().catch(() => null)
  return body && typeof body === 'object' ? body : refuse(400, '요청 본문이 올바르지 않습니다.')
}

/** 본문에 그대로 담겨 온 그림 한 장. */
export async function readImage(request: Request) {
  const type = (request.headers.get('content-type') ?? '').split(';')[0].trim().toLowerCase()
  if (!IMAGE_TYPES.includes(type)) refuse(415, IMAGE_ERRORS[415])
  const bytes = new Uint8Array(await request.arrayBuffer())
  if (!bytes.length) refuse(400, '파일이 비어 있습니다.')
  if (bytes.length > MAX_IMAGE_BYTES) refuse(413, IMAGE_ERRORS[413])
  return { type, bytes }
}

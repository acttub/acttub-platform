/**
 * 운영 API 응답의 모양. 모양을 한 번 적으면 타입과 검사가 함께 나온다. 적지 않은 칸은 버린다.
 * 모양이 다르면 빈 목록으로 보이지 않게 던진다. 화면은 `load` 로 받아 까닭을 적는다.
 * 모양은 파일 맨 위에 한 번만 만든다. 부를 때마다 만들면 그때마다 검사 함수를 새로 짜느라 0.3ms 쯤 더 든다.
 */
import { z } from 'astro/zod'
import { AdminApiError, adminErrorMessage, adminFetch, type AdminOptions } from './admin-api'

export const id = z.guid().toLowerCase()
/** 배우 가명. 서버가 「배우 1234abcd」로 보내도 8자리로 맞춘다. */
export const alias = z.string().toLowerCase().regex(/^(배우 )?[0-9a-f]{8}$/).transform((value) => value.slice(-8))
export const count = z.int().nonnegative()
/** 서버가 아직 안 주는 숫자는 null 로 둔다. */
export const maybeCount = count.nullish().transform((value) => value ?? null)
export const time = z.string().max(64).refine((value) => Number.isFinite(Date.parse(value)))
/** 이름표(`{ draft: '임시저장', … }`)에 있는 값만 받는다. */
export const keyOf = <Key extends string>(labels: Record<Key, unknown>, error?: string) => z.enum(Object.keys(labels) as Key[], error)
export const fields = <Name extends string, T extends z.ZodType>(names: readonly Name[], shape: T) =>
  Object.fromEntries(names.map((name) => [name, shape])) as Record<Name, T>
export const unique = <Row extends { id: string }>(rows: Row[]) => new Set(rows.map((row) => row.id)).size === rows.length

type ReadOptions = AdminOptions & { invalid?: string }

export async function adminRead<T>(path: string, shape: z.ZodType<T>, options: ReadOptions): Promise<T> {
  const parsed = shape.safeParse(await adminFetch(path, options))
  if (!parsed.success) throw new AdminApiError(options.invalid ?? `${options.subject} 응답 형식이 올바르지 않습니다.`)
  return parsed.data
}

/** 읽기에 실패해도 화면은 뜨고, 까닭을 그 자리에 적게 결과와 오류를 함께 준다. */
export async function load<T>(read: () => Promise<T>, fallback: string): Promise<{ data: T | null; error: string | null }> {
  try {
    return { data: await read(), error: null }
  } catch (error) {
    return { data: null, error: adminErrorMessage(error, fallback) }
  }
}

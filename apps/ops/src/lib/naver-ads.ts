/**
 * `sections.naver_ads` — 네이버 검색광고(파워링크)의 캠페인과 쓴 돈.
 *
 * 수집기(볼트 도구/ops-snapshot.py 의 collect_naver_ads)가 15분마다 네이버 검색광고 API 에서 읽는다. 기간 합계는 최근 30일,
 * 날마다의 값은 14일이다. 네이버 보고는 1시간가량 늦을 수 있다. 구역이 없거나 칸이 빠지거나 틀려도 화면이 죽지 않게 기본값으로 읽는다.
 */
import { z } from 'astro/zod'
import { list } from './rows'
import type { SnapshotLike } from './snapshot'

const number = z.number().nullable().catch(null)
const words = z.string().min(1).nullable().catch(null)
/** 빠졌거나 모양이 다른 묶음은 빈 묶음으로 보고 칸마다 기본값을 채운다. */
const box = <Shape extends z.ZodRawShape>(shape: Shape) => z.preprocess((value: any) => ({ ...value }), z.object(shape))
const rows = <Shape extends z.ZodRawShape>(shape: Shape) => z.preprocess(list, z.array(box(shape)))

const naverAds = box({
  window: box({ since: words }),
  totals: box({ clicks: number, cost: number }),
  campaigns: rows({ name: z.string().min(1).catch('이름 없음'), status: words, status_reason: words }),
  daily: rows({ date: words, clicks: z.number().catch(0), cost: z.number().catch(0) }).transform((days) => days.flatMap(({ date, ...day }) => (date ? [{ date, ...day }] : []))),
})

export function deriveNaverAds(section: SnapshotLike['sections'][string]) {
  const data = section?.ok ? section.data : null
  return { ok: !!data, ...naverAds.parse(data) }
}

/** 까닭이 적혀 있으면 상태보다 까닭이 더 자세하다. 멈춘 까닭이 검사 중인지 꺼 둔 것인지 거기에 적힌다. */
export function naverState({ status, status_reason }: { status: string | null; status_reason: string | null }): '켜짐' | '검사 중' | '멈춤' {
  const code = status_reason || status || ''
  return code === 'ELIGIBLE' ? '켜짐' : code.endsWith('_UNDER_REVIEW') ? '검사 중' : '멈춤'
}

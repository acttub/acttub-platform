import { errorStatus } from './api-request.ts';

/** 점검 화면이 스스로 다시 확인하는 간격. 앱이 앞으로 올 때도 확인한다(app/maintenance). */
export const MAINTENANCE_RECHECK_MS = 30_000;

/**
 * 요청 하나로 점검이 풀렸는지 본다. 서버가 답하면(성공이든 4xx 든) 풀렸다. 점검 응답·끊김·시간 초과·다른 5xx 는 아직이다 —
 * Worker 를 뗐는데 서버가 덜 떴을 때도 점검 화면에 머문다.
 */
export async function maintenanceLifted(probe: () => Promise<unknown>): Promise<boolean> {
  try {
    await probe();
    return true;
  } catch (error) {
    const status = errorStatus(error);
    return status !== null && status >= 400 && status < 500;
  }
}

/** 끝나는 예정 시각을 「12월 2일 오전 3:00」처럼 적는다. 점검 페이지(deploy/maintenance)와 같이 한국 시각이다. 못 읽으면 null. */
export function maintenanceUntilLabel(until: string | null, locale: string): string | null {
  if (!until) return null;
  const time = Date.parse(until);
  if (Number.isNaN(time)) return null;
  try {
    return new Intl.DateTimeFormat(locale, {
      timeZone: 'Asia/Seoul',
      month: 'long',
      day: 'numeric',
      hour: 'numeric',
      minute: '2-digit',
    }).format(new Date(time));
  } catch {
    return null;
  }
}

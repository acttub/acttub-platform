import { useSyncExternalStore } from "react";

import { kstDayKey } from "@acttub/shared/kst";

const subscribe = () => () => {};
const today = () => kstDayKey();
const unknown = () => null;

/**
 * 한국 시간의 오늘. 마감 D-day와 「접수 중」인지가 이것을 기준으로 선다.
 * 페이지를 빌드할 때 미리 만들므로 HTML과 첫 렌더에서는 모르고(null), 브라우저에서 바로 채운다.
 */
export function useToday(): string | null {
  return useSyncExternalStore(subscribe, today, unknown);
}

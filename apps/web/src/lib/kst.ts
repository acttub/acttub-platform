const KST_OFFSET_MS = 9 * 60 * 60 * 1000;

/** 한국 시간의 오늘. 공고 날짜가 전부 한국 시각이라 기기 시간대가 아니라 한국 시간으로 자른다. */
export function kstDate(now: Date = new Date()): string {
  return new Date(now.getTime() + KST_OFFSET_MS).toISOString().slice(0, 10);
}

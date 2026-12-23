/**
 * 리딩 듣기 설정(앱 1.1.1, SOMA-952·954) — 배역 고르기 화면에서 고르고 이 기기에 남긴다.
 * - advanceMode: 내 차례를 넘기는 방식(SOMA-1053) — 셋 중 하나다. 예전 「자동 넘김」 스위치는 끄면 목소리로 넘기는
 *   기본이 돼서 「껐는데 멋대로 넘어간다」로 읽혔다.
 *   - voice: 목소리를 듣고 말이 끝나면 넘긴다(회차 advance 'silence', 녹음함). 기본.
 *   - timed: 마이크를 열지 않고 정한 시간(pauseSec)만큼 쉬고 넘긴다(advance 'timed', 녹음 안 함, SOMA-954). 기본 2초.
 *   - manual: [다음]으로만 넘긴다. 녹음·받아쓰기는 그대로 한다(advance 'manual', record 켬).
 *   예전 판이 남긴 handsFree=true 는 timed 로 읽는다. 앞 판으로 되돌려도 읽히게 handsFree 도 같이 남긴다.
 * - rate: 상대 대사(앱이 읽는 모든 목소리)의 재생 속도.
 * - directionVoice: 지문 읽어 주기(SOMA-1117) — 지문 멈춤(SOMA-937) 카드의 지문을 기기 목소리로 읽고, 다 읽으면 다음 대사로
 *   넘긴다. 기본은 끔. 배역을 나눠 읽는 대본에서만 고른다(독백·첫 리딩은 고르지 않는다).
 * 내 배역을 하나도 고르지 않으면 「전체 듣기」다 — 이 설정과 따로, 회차의 내 배역이 비어 있는 것으로 안다.
 */
export const LISTEN_PREFS_KEY = 'acttub.reading.listenPrefs';

export const READING_RATES = [0.8, 1, 1.2, 1.5] as const;
export type ReadingRate = (typeof READING_RATES)[number];

/** 「정한 시간 쉬고 넘기기」에서 내 차례에 쉬는 시간(초) — 배우가 직접 적는다. 이 범위 밖은 받지 않는다. */
export const PAUSE_MIN_SEC = 0.5;
export const PAUSE_MAX_SEC = 30;

export const ADVANCE_MODES = ['voice', 'timed', 'manual'] as const;
export type AdvanceMode = (typeof ADVANCE_MODES)[number];

export type ListenPrefs = { advanceMode: AdvanceMode; rate: ReadingRate; pauseSec: number; directionVoice: boolean };
export const DEFAULT_LISTEN_PREFS: ListenPrefs = { advanceMode: 'voice', rate: 1, pauseSec: 2, directionVoice: false };

/** 남긴 값의 넘김 방식 — 모르는 값이면 예전 handsFree 스위치를 본다. */
export function normalizeAdvanceMode(value: unknown, legacyHandsFree?: unknown): AdvanceMode {
  if ((ADVANCE_MODES as readonly unknown[]).includes(value)) return value as AdvanceMode;
  return legacyHandsFree === true ? 'timed' : 'voice';
}

type Storage = {
  getItem(key: string): Promise<string | null>;
  setItem(key: string, value: string): Promise<void>;
};

function defaultStorage(): Storage {
  // eslint-disable-next-line @typescript-eslint/no-require-imports
  return require('@react-native-async-storage/async-storage').default as Storage;
}

export function normalizeRate(value: unknown): ReadingRate {
  return (READING_RATES as readonly number[]).includes(value as number) ? (value as ReadingRate) : 1;
}

/** 적은 글을 쉬는 시간(초)으로 — 소수 한 자리까지, 쉼표도 소수점으로 본다. 숫자가 아니거나 범위 밖이면 null. */
export function parsePause(text: string): number | null {
  const n = readPauseNumber(text);
  return n !== null && n >= PAUSE_MIN_SEC && n <= PAUSE_MAX_SEC ? n : null;
}

/** 적은 글의 숫자(소수 한 자리로 반올림, 쉼표는 소수점) — 범위는 보지 않는다. 숫자가 아니면 null. */
function readPauseNumber(text: string): number | null {
  const raw = (text ?? '').trim().replace(',', '.');
  if (!/^\d+(\.\d*)?$|^\.\d+$/.test(raw)) return null;
  const n = Math.round(Number(raw) * 10) / 10;
  return Number.isFinite(n) ? n : null;
}

export function normalizePause(value: unknown): number {
  return typeof value === 'number' && parsePause(String(value)) !== null ? (parsePause(String(value)) as number) : DEFAULT_LISTEN_PREFS.pauseSec;
}

export async function loadListenPrefs(storage: Storage = defaultStorage()): Promise<ListenPrefs> {
  try {
    const raw = await storage.getItem(LISTEN_PREFS_KEY);
    if (!raw) return DEFAULT_LISTEN_PREFS;
    const parsed = JSON.parse(raw) as Partial<ListenPrefs> & { handsFree?: unknown };
    return {
      advanceMode: normalizeAdvanceMode(parsed.advanceMode, parsed.handsFree),
      rate: normalizeRate(parsed.rate),
      pauseSec: normalizePause(parsed.pauseSec),
      directionVoice: parsed.directionVoice === true,
    };
  } catch {
    return DEFAULT_LISTEN_PREFS;
  }
}

export async function saveListenPrefs(prefs: ListenPrefs, storage: Storage = defaultStorage()): Promise<void> {
  try {
    const advanceMode = normalizeAdvanceMode(prefs.advanceMode);
    await storage.setItem(
      LISTEN_PREFS_KEY,
      JSON.stringify({ advanceMode, handsFree: advanceMode === 'timed', rate: normalizeRate(prefs.rate), pauseSec: normalizePause(prefs.pauseSec), directionVoice: prefs.directionVoice === true }),
    );
  } catch {
    // 못 남겨도 이번 회차는 고른 대로 간다.
  }
}

/** 속도 칸의 숫자 — 「1」「1.2」. 단위(배·x)는 번역 키 reading.rateValue 가 붙인다. */
export function rateLabel(rate: number): string {
  return Number.isInteger(rate) ? rate.toFixed(0) : String(rate);
}

/** 자동 넘김에서 내 차례에 쉬는 시간(ms) — 고른 초 그대로다. 읽는 속도와 상관없다. */
export function pauseMsFor(pauseSec: number): number {
  return normalizePause(pauseSec) * 1000;
}

/**
 * 쉬는 시간 칸을 떠날 때(SOMA-1290) — 숫자면 0.5~30초 안으로 당겨 받는다(40 → 30, 0 → 0.5). 숫자가 아니면 null 이라
 * 화면이 마지막 바른 값으로 돌린다. 적는 동안의 검사는 parsePause 그대로다(범위 밖이면 칸이 빨갛고 시작이 막힌다).
 */
export function clampPause(text: string): number | null {
  const n = readPauseNumber(text);
  return n === null ? null : Math.min(PAUSE_MAX_SEC, Math.max(PAUSE_MIN_SEC, n));
}

/**
 * 리딩 시작 화면에서 설정을 접었을 때의 한 줄(SOMA-1290) — 고를 수 있는 것만 지금 값으로 늘어놓는다.
 * - full(배역을 나눠 읽음): 넘기기 · 속도 · 가리기. 정한 시간 넘기기는 쉬는 초를 같이(「정한 시간 2초」).
 * - mono(독백): 넘기기를 고르지 않으니 속도 · 가리기.
 * - listenAll(전체 듣기): 내 차례가 없으니 속도만.
 * 지문 읽어 주기(SOMA-1117)는 켰을 때만 끝에 붙인다(「· 지문 읽기」). 독백은 고르지 않으니 붙이지 않는다.
 */
export type ListenScope = 'full' | 'mono' | 'listenAll';

export function listenSummary(
  { scope, prefs, masked }: { scope: ListenScope; prefs: ListenPrefs; masked: boolean },
  t: (key: string, params?: Record<string, string | number>) => string,
): string {
  const rate = t('reading.rateValue', { rate: rateLabel(prefs.rate) });
  const direction = prefs.directionVoice ? [t('reading.directionVoiceSummary')] : [];
  if (scope === 'listenAll') return [rate, ...direction].join(' · ');
  const mask = t(masked ? 'reading.maskSummaryOn' : 'reading.maskSummaryOff');
  if (scope === 'mono') return [rate, mask].join(' · ');
  const advance =
    prefs.advanceMode === 'timed'
      ? t('reading.advanceTimedSummary', { sec: normalizePause(prefs.pauseSec) })
      : t(prefs.advanceMode === 'manual' ? 'reading.advanceManual' : 'reading.advanceVoice');
  return [advance, rate, mask, ...direction].join(' · ');
}

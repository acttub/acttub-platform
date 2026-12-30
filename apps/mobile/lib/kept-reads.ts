/**
 * 화면에 그리는 GET 답을 주소별로 남겨 둔다 — 열어 본 화면을 다시 열 때 서버를 기다리지 않는다.
 *
 * 남은 답이 있으면 바로 주고 뒤에서 새로 받는다. 새 답의 뜻이 다르면 알리고(onKeptChange), 보이는 화면은 `useKeptChange` 로
 * 받기를 한 번 더 불러 새 답으로 그린다. 연결이 끊겨 새로 못 받으면 남은 답을 그대로 둔다.
 *
 * - `screenApi.…`(lib/screen-api)으로 부른 답만 남긴다. 답을 보고 무엇을 할지 정하는 자리, 고치는 화면, 결제·권한·동의·내 정보에는 `api.…` 를 쓴다.
 * - 앱이 서버를 바꾸면 그 영역의 답을 버린다(TOUCHES). 방금 바꾼 것이 옛 모습으로 돌아가 보이지 않게. 뒤에서 받던 답이 그렇게 낡으면
 *   쓰기가 끝난 뒤 다시 받는다. 쓰는 도중의 답을 그리면 방금 누른 것이 되돌아가 보인다.
 * - 메모리에만 둔다. 열쇠에 로그인 세션 번호가 들어 있어 다른 계정의 답은 쓰이지 않고, resetKeptReads 가 비운다.
 */
type Kept = { text: string | null; error: unknown; at: number; signed: boolean };

/** 쓰기마다 버릴 답. null 이면 화면에 그리는 답을 바꾸지 않는 쓰기다. 여기 없는 쓰기는 모두 버린다. */
const TOUCHES: [RegExp, RegExp | null][] = [
  [/^\/v2\/(?:auth|ads|push-|billing|invite|support|consents)|\/reading\/voice$|\/me\/(?:airbridge-device|discovery|signup-attribution|notification-settings)$|\/(?:views|share-frames)$/, null],
  [/^\/v2\/me\/notifications/, /^\/v2\/me\/notifications/],
  [/^\/v2\/messages\/conversations\/[^/]+\/read$/, /^\/v2\/messages\/(?:unread-count|conversations(?:\?|$))/],
  [/^\/v2\/messages/, /^\/v2\/messages/],
  [/^\/v2\/portfolio/, /^\/v2\/portfolio/],
  [/^\/v2\/sample-scripts(?:\/[^/]+\/(?:revisions|restore))?$/, null],
  [/^\/v2\/(?:reading|practices|coach|videos\/intents)/, /^\/v2\/(?:reading|practices|coach|videos)/],
];
const EVERYTHING = /^/;

/** 여러 화면이 들어올 때마다 묻는 목록. 이 시간 안이면 다시 묻지 않는다. */
const LISTS = /^\/v2\/(?:practices(?:\/days)?|reading\/scripts(?:\/[^/?]+\/sessions)?|challenges|me\/(?:challenge-entries|saved-entries)|community\/(?:categories|posts)|app\/posters|admissions|auditions)(?:\?|$)/;
const LIST_FRESH_MS = 30_000;
/** 알림을 받고 다시 읽을 때와 누르는 순간 미리 받은 것을 쓰는 시간. */
const FRESH_MS = 1_500;
/** 영상·사진의 임시 주소는 10분 산다. 주소가 든 답은 이만큼까지만 먼저 보인다. */
const SIGNED_MS = 5 * 60_000;
const MAX_ENTRIES = 80;
const SIGNATURE = /\?X-Amz-[^"\\]*/g;

const kept = new Map<string, Kept & { path: string }>();
/** 서버에 묻고 있는 것. 묻는 사이 그 답을 건드린 쓰기가 있었으면 stale 이다. */
const asking = new Set<{ path: string; stale: boolean }>();
/** 아직 끝나지 않은 쓰기와 그 쓰기가 건드리는 주소. */
const writing = new Map<Promise<void>, RegExp>();
/** 계정이 바뀐 횟수. */
let resets = 0;
let drops = 0;
const listeners = new Set<() => void>();
let told = 0;
let telling = false;

const tell = () => {
  if (telling) return;
  telling = true;
  // 한꺼번에 온 답은 한 번만 알린다.
  setTimeout(() => {
    telling = false;
    told += 1;
    for (const listener of [...listeners]) listener();
  }, 16);
};

const statusOf = (error: unknown) => (error as { status?: number } | null)?.status;
/** 서버가 분명히 「없다」고 답한 것. 연결 실패와 달리 이것도 답이다. 403 은 지금 들어가지 못한다는 뜻(동의, 프로필, 회원 전용)이라 답이 아니다. */
const isAnswer = (error: unknown) => [404, 410].includes(statusOf(error) ?? 0);
const same = (a: Kept, b: Kept) =>
  a.text === b.text ? statusOf(a.error) === statusOf(b.error) : a.text !== null && b.text !== null && a.signed && a.text.replace(SIGNATURE, '') === b.text.replace(SIGNATURE, '');

/** screen: 남은 답을 먼저 주고 뒤에서 새로 받는다. ahead: 방금 미리 받은 답만 쓴다(그보다 오래됐으면 새로 받는다). */
export type KeptMode = 'screen' | 'ahead';
let mode: KeptMode | null = null;
/** 이 안에서 바로 부른 요청은 남은 답을 쓴다. */
export function readKept<T>(how: KeptMode, call: () => T): T {
  mode = how;
  try {
    return call();
  } finally {
    mode = null;
  }
}
export const forScreen = <T>(call: () => T): T => readKept('screen', call);
export const keptMode = (): KeptMode | null => mode;

export function onKeptChange(listener: () => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}
/** 지금까지 알린 횟수. 듣지 못한 사이에 바뀌었는지 본다. */
export const keptChanges = (): number => told;

/** 계정이 바뀌었다. 묻고 있던 답도 남기지 않는다. */
export function resetKeptReads(): void {
  resets += 1;
  kept.clear();
}

/** 남은 답을 버리고 묻고 있던 답은 낡은 것으로 친다. */
export function dropKept(reads: RegExp = EVERYTHING): void {
  drops += 1;
  for (const [key, { path }] of kept) if (reads.test(path)) kept.delete(key);
  for (const one of asking) if (reads.test(one.path)) one.stale = true;
}

/** 지금까지 버린 횟수. 버리기 앞에 보낸 물음인지 가린다. */
export const keptDrops = (): number => drops;

/** 앱이 서버를 바꾸는 요청을 보낼 때 부른다. 요청(sent)이 끝나면 그사이 받은 것까지 한 번 더 버린다. */
export function dropTouched(path: string, sent?: Promise<unknown>): void {
  const rule = TOUCHES.find(([write]) => write.test(path));
  const reads = rule ? rule[1] : EVERYTHING;
  if (!reads) return;
  dropKept(reads);
  if (!sent) return;
  const again = () => dropKept(reads);
  const done: Promise<void> = sent.then(again, again).then(() => void writing.delete(done));
  writing.set(done, reads);
}

/** 이 주소를 건드리는 쓰기가 모두 끝나기를 기다린다. 기다리는 사이 보낸 것도 기다린다. */
async function writesEnd(path: string): Promise<void> {
  for (const [done, reads] of writing) if (reads.test(path)) await done;
}

export async function keptRead<T>(how: KeptMode, key: string, path: string, ask: () => Promise<T>, textOf: (value: T) => string): Promise<T> {
  const had = kept.get(key);
  const since = resets;
  const fresh = async (one = { path, stale: false }) => {
    const keep = (text: string | null, error: unknown) => {
      if (one.stale || since !== resets) return;
      const next = { path, text, error, at: Date.now(), signed: text !== null && text.includes('X-Amz-') };
      kept.delete(key);
      kept.set(key, next);
      if (kept.size > MAX_ENTRIES) kept.delete(kept.keys().next().value as string);
      if (had && !same(had, next)) tell();
    };
    asking.add(one);
    try {
      const value = await ask();
      keep(textOf(value), null);
      return value;
    } catch (error) {
      if (isAnswer(error)) keep(null, error);
      throw error;
    } finally {
      asking.delete(one);
    }
  };
  /** 화면에는 남은 답을 주고 뒤에서 받는다. 받는 사이 낡았으면 그 쓰기가 끝난 뒤 다시 받는다. */
  const behind = async (): Promise<void> => {
    const one = { path, stale: false };
    await fresh(one).catch(() => undefined);
    if (!one.stale) return;
    await writesEnd(path);
    if (since === resets) await behind();
  };
  const age = had ? Date.now() - had.at : 0;
  if (!had || (had.signed && age > SIGNED_MS) || (how === 'ahead' && age > FRESH_MS)) return fresh();
  if (age > (LISTS.test(path) ? LIST_FRESH_MS : FRESH_MS)) void behind();
  if (had.text === null) throw had.error;
  return JSON.parse(had.text) as T;
}

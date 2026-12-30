/**
 * 상대 대사를 어느 목소리로 낼지(reading.cast · reading.session).
 *
 * 앱 목소리(Supertonic 모델)를 못 쓰는 기기는 기기 저장소에 표시해 두고 다시 받지 않는다. 불러오기가 두 번 이어서 어긋났을 때만
 * 표시한다 — 한 번은 배우가 앱을 밀어서 끈 것일 수 있다. 어긋난 것은 불러오기 실패(model_load)와, 시작 표시만 있고 끝 표시 없이
 * 앱이 다시 켜진 것(꺼진 것으로 본다)이다. 앱 버전이 바뀌면 표시를 풀고 한 번 다시 해 본다.
 * 표시된 기기에서는 묻지 않고 ①고품질 목소리(서버) → ②기기 기본 목소리 → ③글로 보기 순으로 자동이고, ②·③으로
 * 가는 첫 회차에만 안내 화면(R9.7)을 한 번 보인다.
 *
 * 한계: 내려받기 전에 메모리(Device.totalMemory)로 거르지 않는다 — 기준값을 저사양 기기에서 재지 않았다.
 * 재서 정하면 readAppVoiceSupport 가 표시를 읽기 전에 기준 아래를 unsupported 로 돌려주면 된다.
 */
/** 값은 「1@앱 버전」, 안내를 봤으면 「noticed@앱 버전」. 버전이 없는 옛 값은 다른 버전의 것으로 본다. */
export const APP_VOICE_UNSUPPORTED_KEY = 'acttub.reading.appVoiceUnsupported';
export const MODEL_LOAD_STARTED_KEY = 'acttub.reading.modelLoadStarted';
/** 이어서 어긋난 횟수. 한 번이라도 다 올리면 지운다. */
export const MODEL_LOAD_FAILURES_KEY = 'acttub.reading.modelLoadFailures';
const FAILURES_TO_GIVE_UP = 2;

type Storage = {
  getItem(key: string): Promise<string | null>;
  setItem(key: string, value: string): Promise<void>;
  removeItem(key: string): Promise<void>;
};

function defaultStorage(): Storage {
  // eslint-disable-next-line @typescript-eslint/no-require-imports
  return require('@react-native-async-storage/async-storage').default as Storage;
}

function appVersion(): string {
  try {
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    return (require('expo-constants').default as { expoConfig?: { version?: string } }).expoConfig?.version ?? '';
  } catch {
    return '';
  }
}

export type AppVoiceSupport = { unsupported: false } | { unsupported: true; noticed: boolean };

let tail: Promise<unknown> = Promise.resolve();
/** 표시를 읽고 고치는 일을 차례로 한다 — 두 화면이 함께 읽으면 한 번 꺼진 것을 두 번으로 센다. 저장소를 못 쓰면 fallback. */
function inTurn<T>(work: () => Promise<T>, fallback: T): Promise<T> {
  const next = tail.then(work).catch(() => fallback);
  tail = next;
  return next;
}

/** 이번 실행에서 시작한 불러오기가 도는 중이다 — 남은 시작 표시가 지난번에 꺼진 흔적이 아니다. */
let loading = false;

/** 어긋난 것을 한 번 세고, 이어서 두 번째면 못 쓰는 기기로 굳힌다. 굳혔으면 true. */
async function countFailure(storage: Storage, version: string): Promise<boolean> {
  const failures = Number((await storage.getItem(MODEL_LOAD_FAILURES_KEY)) ?? 0) + 1;
  await storage.removeItem(MODEL_LOAD_STARTED_KEY);
  if (failures < FAILURES_TO_GIVE_UP) {
    await storage.setItem(MODEL_LOAD_FAILURES_KEY, String(failures));
    return false;
  }
  await storage.setItem(APP_VOICE_UNSUPPORTED_KEY, `1@${version}`);
  await storage.removeItem(MODEL_LOAD_FAILURES_KEY);
  return true;
}

/** 표시를 읽는다. 지난 실행에서 끝 표시 없이 남은 불러오기는 여기서 센다. 못 읽으면 쓸 수 있는 것으로 본다. */
export function readAppVoiceSupport(storage: Storage = defaultStorage(), version: string = appVersion()): Promise<AppVoiceSupport> {
  return inTurn<AppVoiceSupport>(async () => {
    const flag = await storage.getItem(APP_VOICE_UNSUPPORTED_KEY);
    if (flag) {
      const [state, markedAt] = flag.split('@');
      if (markedAt === version) return { unsupported: true, noticed: state === 'noticed' };
      // 앱이 바뀌었다 — 한 번만 더 해 보고, 또 어긋나면 바로 굳힌다.
      await storage.removeItem(APP_VOICE_UNSUPPORTED_KEY);
      await storage.setItem(MODEL_LOAD_FAILURES_KEY, String(FAILURES_TO_GIVE_UP - 1));
    }
    if (!loading && (await storage.getItem(MODEL_LOAD_STARTED_KEY)) && (await countFailure(storage, version))) {
      return { unsupported: true, noticed: false };
    }
    return { unsupported: false };
  }, { unsupported: false });
}

export function markModelLoadStarted(storage: Storage = defaultStorage()): Promise<void> {
  loading = true;
  return inTurn(() => storage.setItem(MODEL_LOAD_STARTED_KEY, '1'), undefined);
}

/**
 * 불러오기가 끝났다 — ready 는 다 올렸다, broken 은 모델을 못 올렸다, stopped 는 그 밖의 까닭(네트워크·저장 공간)으로 그만뒀다.
 * broken 이 이어서 두 번째면 이 기기를 못 쓰는 기기로 굳히고 true 를 준다.
 */
export function markModelLoadEnded(outcome: 'ready' | 'broken' | 'stopped', storage: Storage = defaultStorage(), version: string = appVersion()): Promise<boolean> {
  loading = false;
  return inTurn(async () => {
    if (outcome === 'broken') return countFailure(storage, version);
    await storage.removeItem(MODEL_LOAD_STARTED_KEY);
    if (outcome === 'ready') await storage.removeItem(MODEL_LOAD_FAILURES_KEY);
    return false;
  }, false);
}

export function markAppVoiceNoticed(storage: Storage = defaultStorage(), version: string = appVersion()): Promise<void> {
  return inTurn(() => storage.setItem(APP_VOICE_UNSUPPORTED_KEY, `noticed@${version}`), undefined);
}

/** 상대 대사를 내는 방식. cloud 는 서버 고품질 목소리, supertonic 은 기기에 받은 앱 목소리, device_voice 는 OS 음성. */
/** example 은 예시 대본의 미리 만든 서버 음성(example-audio) — 고르는 곳은 실행 화면이다(choosePartnerVoice 는 모른다). */
export type PartnerVoiceEngine = 'supertonic' | 'cloud' | 'example' | 'device_voice' | 'text_only';

/** 쓸 수 있는 것 가운데 가장 좋은 것. appVoice 는 모델을 쓸 수 있고(기기가 되고) 받기로 한 경우만 true. */
export function choosePartnerVoice(input: { cloud: boolean; appVoice: boolean; deviceVoice: boolean }): PartnerVoiceEngine {
  if (input.cloud) return 'cloud';
  if (input.appVoice) return 'supertonic';
  return input.deviceVoice ? 'device_voice' : 'text_only';
}

/**
 * 기기에 그 말의 음성이 있는가. 말 코드는 첫 조각(ko·en)만 맞춘다(ko-KR·ko_KR 모두 한국어).
 * 목록이 비어 있으면 있는 것으로 본다 — 안드로이드는 음성 엔진이 뜨기 전에 빈 목록을 주는데 그때도 Speech.speak 는 된다.
 */
export function voiceSupportsLocale(voices: { language: string }[], locale: string): boolean {
  if (voices.length === 0) return true;
  const want = locale.split(/[-_]/)[0].toLowerCase();
  return voices.some((v) => (v.language ?? '').split(/[-_]/)[0].toLowerCase() === want);
}

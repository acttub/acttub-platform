/**
 * 대본 리딩용 온디바이스 음성 엔진 (SOMA-527).
 * 스파이크(SOMA-500)에서 검증한 다운로드→로드→합성 흐름을 재사용 가능한 싱글턴으로 묶었다.
 *
 * ensureReady():   모델 4개 + 설정 + 음성 스타일을 1회 준비(다운로드 캐시 + ORT 세션 로드).
 * synthesize(text): 한 문장을 만들어 파일로 남기고 그 자리를 돌려준다. 소리는 내지 않는다.
 * play(uri):        만들어 둔 파일을 틀고, 끝날 즈음 resolve 한다.
 * speak(text):      위 둘을 이어서 한다(만들어 둔 것이 없을 때 쓰는 길).
 * prepareInBackground(): 화면을 막지 않고 미리 준비한다 — 받아 둔 모델은 바로 올리고, 없으면 기기 목소리로 읽을 때 Wi-Fi 에서만 받는다. ensureReady 와 같은 준비를 나눠 쓴다.
 * hold():           목소리를 쓰는 화면이 열려 있는 동안 모델을 붙잡는다. 모두 닫히면 잠시 뒤 메모리에서 놓는다.
 * stop():           재생만 멈춘다. 만들던 것은 건드리지 않는다.
 *
 * 만들기와 재생을 나눈 이유는 미리 만들어 두기 위해서다 (SOMA-547) — 읽는 동안 다음 줄을
 * 만들어 두면 차례가 왔을 때 기다림이 없다.
 * 프리셋과 속도는 호출마다 지정하며, 미리 생성한 음성도 같은 설정으로 구분한다.
 */
import { type AudioPlayer, createAudioPlayer, setAudioModeAsync } from 'expo-audio';
import { File, Paths } from 'expo-file-system';

import { disposeAudioPlayer } from '../../audio-dispose.ts';
import { currentLanguage, translate as t } from '../../i18n.ts';
import { shouldSkipCloudVoiceForLine, shouldStopCloudVoiceForSession, type CloudVoiceError } from '../cloud-voice.ts';
import { normalizeFloatSamples } from '../loudness.ts';
import { currentNetworkType } from '../network';
import { readAppVoiceSupport } from '../voice-capability.ts';
import { deviceStyleOf } from '../voice-set.ts';
import { activeVariant, assetsPresent, downloadAssets, downloadVoiceStyle, MODEL_KINDS, type ModelKind } from './assets';
import type { VoiceProgress } from './download-progress.ts';
import { loadOnnx, loadVoiceStyle, TextToSpeech, writeWavFile } from './helper.native.js';
import { readingPlaybackRate } from './playback-rate.ts';
import { createSpeechQueue, type SpeechLine, type SpeechQueue } from './prefetch.ts';
import { speechScriptFileName } from './speech-file.ts';
import { speechKey } from './speech-key.ts';
import { VoicePrepareError } from './voice-errors.ts';

type ProgressFn = (progress: VoiceProgress) => void;
type Timer = ReturnType<typeof setTimeout> | undefined;

/** 기본 음성 프리셋. 준비할 때 함께 올리고, 다른 프리셋을 받지 못하면 이것으로 읽는다. */
const DEFAULT_PRESET = 'M1';
/** 되돌리기 단계. */
const STEPS = 8;

let tts: TextToSpeech | null = null;
/** 프리셋 id → 로드한 스타일. */
const styles = new Map<string, ReturnType<typeof loadVoiceStyle>>();
let player: AudioPlayer | null = null;
let finishPlayback: (() => void) | null = null;
let playbackEpoch = 0;
let synthesisTail: Promise<unknown> = Promise.resolve();
let readyPromise: Promise<void> | null = null;
/** 준비를 지켜보는 화면들. 미리 받기가 먼저 시작했어도 나중에 온 화면이 진행을 받는다. */
const listeners = new Set<ProgressFn>();
let lastProgress: VoiceProgress | null = null;

function report(progress: VoiceProgress) {
  lastProgress = progress;
  for (const fn of [...listeners]) {
    try {
      fn(progress);
    } catch {}
  }
}

export const isReady = (): boolean => tts !== null;

/** 모델·설정·음성 스타일을 1회 준비한다. 여러 번 불러도 실제 준비는 한 번만. */
export function ensureReady(onProgress: ProgressFn = () => {}): Promise<void> {
  if (tts) return Promise.resolve();
  listeners.add(onProgress);
  const detach = () => void listeners.delete(onProgress);
  if (readyPromise && lastProgress) onProgress(lastProgress);
  const work = (readyPromise ??= prepare().catch((e) => {
    if (readyPromise === work) readyPromise = null;
    throw e;
  }));
  work.then(detach, detach);
  return work;
}

async function prepare(): Promise<void> {
  lastProgress = null;
  const assets = await downloadAssets(activeVariant(), DEFAULT_PRESET, report);
  const options = { executionProviders: ['xnnpack'], graphOptimizationLevel: 'all', intraOpNumThreads: 4 };
  report({ phase: 'load', done: 0, total: MODEL_KINDS.length });
  const sessions: Partial<Record<ModelKind, Awaited<ReturnType<typeof loadOnnx>>>> = {};
  try {
    for (const [i, kind] of MODEL_KINDS.entries()) {
      const path = assets.modelPaths[kind];
      sessions[kind] = await loadOnnx(path, options).catch(() => loadOnnx(path, { ...options, executionProviders: ['cpu'] }));
      report({ phase: 'load', done: i + 1, total: MODEL_KINDS.length });
    }
    styles.set(DEFAULT_PRESET, loadVoiceStyle(assets.style));
    tts = new TextToSpeech(assets.cfgs, assets.indexer, sessions);
  } catch (cause) {
    await releaseAll(sessions);
    throw new VoicePrepareError('model_load', 'model load failed', { cause });
  }
  await setAudioModeAsync({ playsInSilentMode: true }).catch(() => {});
  report({ phase: 'ready' });
}

async function releaseAll(sessions: Record<string, { release(): Promise<void> }>): Promise<void> {
  for (const session of Object.values(sessions)) {
    try {
      await session.release();
    } catch {}
  }
}

/** 목소리를 쓰는 화면이 모두 닫히고 이만큼 지나면 모델을 놓는다. 바로 다시 들어온 배우가 또 기다리지 않게 조금 둔다. */
export const UNLOAD_AFTER_MS = 30_000;
let holders = 0;
let unloadTimer: Timer;

/** 목소리를 쓰는 화면이 열려 있는 동안 모델을 붙잡는다. 돌려준 함수로 놓는다. */
export function hold(): () => void {
  holders += 1;
  clearTimeout(unloadTimer);
  let held = true;
  return () => {
    if (!held) return;
    held = false;
    holders -= 1;
    if (holders === 0) unloadTimer = setTimeout(() => void unload(), UNLOAD_AFTER_MS);
  };
}

/** 모델을 메모리에서 놓는다. 준비 중이거나 만드는 중이면 끝난 뒤에 놓고, 그사이 화면이 다시 열렸으면 그대로 둔다. */
async function unload(): Promise<void> {
  await readyPromise?.catch(() => undefined);
  synthesisTail = synthesisTail.then(async () => {
    if (holders > 0 || !tts) return;
    const { sessions } = tts;
    tts = null;
    styles.clear();
    readyPromise = null;
    await releaseAll(sessions);
  });
}

/**
 * 화면을 막지 않고 기기 목소리를 미리 준비한다(배역·범위 화면). 받아 둔 모델은 네트워크와 상관없이
 * 메모리에 올리고(SOMA-973 — 첫 미리 듣기가 로드까지 기다리지 않게), 없으면 이 대본을 기기 목소리로 읽을 때만(mayDownload)
 * Wi-Fi 에서 받는다(SOMA-494). 고품질 목소리로 읽는 배우의 폰에 쓰지 않을 모델 약 400MB 를 두지 않는다.
 * 실패도 알리지 않는다 — 실패하면 쓰는 화면이 평소처럼 받거나 묻는다. 진행 중인 준비가 있으면 그것을 나눠 쓴다.
 * 앱 목소리를 못 쓰는 기기(voice-capability)는 받지도 올리지도 않는다.
 */
export async function prepareInBackground(mayDownload: Promise<boolean>): Promise<void> {
  try {
    if (tts || readyPromise || (await readAppVoiceSupport()).unsupported) return;
    if (!assetsPresent(activeVariant()) && (!(await mayDownload) || (await currentNetworkType()) !== 'wifi')) return;
    if (!tts && !readyPromise) await ensureReady();
  } catch {}
}

/** 지금 설정으로 이 문장이 갖게 될 열쇠. 파일 이름과 캐시가 이것으로 갈린다. */
export const keyFor = (text: string, preset = DEFAULT_PRESET, speed = 1, locale: string = currentLanguage()): string =>
  speechKey({ text, locale, preset, variant: activeVariant(), steps: STEPS, speed });

/** 프리셋의 스타일을 올려 두고 쓸 프리셋을 돌려준다. 처음이면 받아서 올리고, 받지 못하면 기본 프리셋이다. */
async function usablePreset(preset: string): Promise<string> {
  try {
    if (!styles.has(preset)) styles.set(preset, loadVoiceStyle(await downloadVoiceStyle(activeVariant(), preset)));
    return preset;
  } catch {
    return DEFAULT_PRESET;
  }
}

/**
 * 미리 생성과 화면의 즉시 요청도 같은 엔진을 한 번에 하나만 사용한다.
 * isStale 이 차례가 왔을 때 true 면 만들지 않고 null 을 돌려준다 — [다음]을 연타해 지나간 줄들이 줄을 서 있으면
 * 도착한 줄이 그 줄들을 다 만들 때까지 소리 없이 기다리게 된다.
 * preset 은 목소리 자리(M1~F5)다.
 */
export function synthesize(
  text: string,
  scriptId: string,
  preset = DEFAULT_PRESET,
  options: { speed?: number; lang?: string; isStale?: () => boolean } = {},
): Promise<string | null> {
  const style = deviceStyleOf(preset);
  const work = synthesisTail.then(() => {
    if (options.isStale?.()) return null;
    return synthesizeOne(text, scriptId, style, options.speed ?? 1, options.lang ?? currentLanguage());
  });
  synthesisTail = work.catch(() => undefined);
  return work;
}

async function synthesizeOne(raw: string, scriptId: string, style: string, speed: number, lang: string): Promise<string | null> {
  if (!tts) throw new Error(t('reading.voiceNotReady'));
  const text = (raw ?? '').trim();
  if (!text) return null;
  const fileFor = (preset: string) => new File(Paths.cache, speechScriptFileName(scriptId, keyFor(text, preset, speed, lang)));
  const wanted = fileFor(style);
  if (wanted.exists) return wanted.uri;

  // 요청한 목소리를 못 받아 기본 목소리로 읽었으면 기본 목소리의 열쇠로 남긴다. 요청한 열쇠로 남기면 나중에 그
  // 목소리를 받을 수 있게 돼도 저장본이 이미 있다며 계속 기본 목소리가 재생된다.
  const used = await usablePreset(style);
  const out = used === style ? wanted : fileFor(used);
  if (out.exists) return out.uri;
  // 모델은 31개 말을 읽을 줄 안다. 줄의 말(SOMA-751, line-language)을 받으면 그 말로, 아니면 앱을 쓰는 말로 읽는다(SOMA-544).
  // 말속도는 호출마다 바꿀 수 있다(듣고 따라 하기의 천천히 0.7×).
  const samples = await tts.call(text, lang, styles.get(used), STEPS, speed, 0.1);
  // 기기 목소리는 고품질 목소리보다 작게 나와 세기를 맞춘다(SOMA-664).
  out.writeSync(writeWavFile(normalizeFloatSamples(samples, { maxGain: 3 }), tts.sampleRate));
  return out.uri;
}

/** 재생이 시작됐다는 상태가 이만큼 안 오면 멈춘 것으로 본다 — 소리 없이 「읽는 중」에 갇히지 않게(SOMA-906). */
export const PLAYBACK_START_TIMEOUT_MS = 5_000;
/** 소리 길이를 안 뒤로는 남은 길이에 이만큼 더 기다려도 끝 사건이 없으면 끝난 것으로 본다. */
export const PLAYBACK_END_MARGIN_MS = 3_000;
/** 남은 길이가 이보다 짧을 때의 멈춤은 끝난 것이다 — iOS 는 끝날 때 멈춤 상태가 끝 사건보다 먼저 오기도 한다. */
const PLAYBACK_CUT_MIN_LEFT_S = 0.3;

const cutListeners = new Set<() => void>();
/**
 * 읽던 소리가 밖에서 끊긴 것(전화·이어폰 뽑힘)을 듣는다. 끊긴 재생은 실패가 아니라 끝난 것으로 돌아오므로, 다음 줄로 넘기지 않으려면
 * 여기서 멈춤으로 바꿔 둔다.
 */
export function onPlaybackCut(listener: () => void): () => void {
  cutListeners.add(listener);
  return () => void cutListeners.delete(listener);
}

/**
 * 저장본의 길이가 아직 0이어도 실제 재생 완료를 기다린다(Expo SDK 54 playbackStatusUpdate).
 * 다만 끝 사건만 믿고 끝없이 기다리지는 않는다(SOMA-906, iOS 0.1.5에서 소리 없이 줄이 멈춤):
 * - 재생기가 실패를 알리거나 정해진 시간 안에 재생을 시작하지 못하면 reject 한다. 부르는 쪽이 다른 목소리로 넘긴다.
 * - 재생은 시작했는데 끝 사건이 오지 않으면 소리 길이 + 여유 뒤에 끝난 것으로 본다.
 */
export async function play(uri: string): Promise<void> {
  stop();
  const current = createAudioPlayer({ uri });
  player = current;
  // 리딩 속도(SOMA-952). 높낮이는 그대로 두고 빠르기만 바꾼다.
  const rate = readingPlaybackRate();
  if (rate !== 1) {
    try {
      current.shouldCorrectPitch = true;
      current.setPlaybackRate(rate, 'high');
    } catch {
      // 속도를 못 바꾸는 재생기면 보통 속도로 튼다.
    }
  }
  await new Promise<void>((resolve, reject) => {
    let started = false;
    let startTimer: Timer;
    let endTimer: Timer;
    let subscription: { remove(): void } | undefined;
    // 끝났거나 실패했거나 stop() 이 끊었다. stop() 이면 재생기는 stop() 이 바로 놓는다.
    const release = () => {
      clearTimeout(startTimer);
      clearTimeout(endTimer);
      subscription?.remove();
      subscription = undefined;
      if (finishPlayback === done) finishPlayback = null;
    };
    const done = (error?: VoicePrepareError) => {
      release();
      if (player === current) {
        // 다 쓴 재생기는 바로 놓는다. 남겨 두면 다음 줄까지 상태 갱신이 계속 돌아 메모리가 찬다(0.1.2 안드로이드 OOM).
        // 사건 처리 도중에 놓지 않도록 한 박자 뒤에.
        player = null;
        setTimeout(() => disposeAudioPlayer(current), 0);
      }
      if (error) reject(error);
      else resolve();
    };
    const fail = (reason: string) => done(new VoicePrepareError('playback', `재생 실패: ${reason}`));
    finishPlayback = done;
    subscription = current.addListener('playbackStatusUpdate', (status) => {
      if (status.didJustFinish) return done();
      if (status.playbackState === 'failed') return fail('failed');
      const at = status.currentTime ?? 0;
      if (!started && (status.playing || at > 0)) {
        started = true;
        clearTimeout(startTimer);
      }
      if (!started || !(status.duration > 0)) return;
      const left = Math.max(0, status.duration - at);
      // 우리가 멈춘 것은 stop() 이 구독을 먼저 끊으므로 여기 오지 않는다. 버퍼를 채우는 중은 멈춤이 아니다.
      if (status.timeControlStatus === 'paused' && !status.isBuffering && left > PLAYBACK_CUT_MIN_LEFT_S) {
        for (const listener of [...cutListeners]) listener();
        if (finishPlayback === done) done();
        return;
      }
      endTimer ??= setTimeout(() => done(), (left * 1000) / rate + PLAYBACK_END_MARGIN_MS);
    });
    startTimer = setTimeout(() => {
      if (!started) fail('not_started');
    }, PLAYBACK_START_TIMEOUT_MS);
    try {
      current.play();
    } catch (error) {
      release();
      reject(error);
    }
  });
}

/** 재생에 실패한 저장본을 지운다 — 다음에는 다시 받거나 다시 만든다. 지우지 못해도 넘어간다. */
export function discardSpeechFile(uri: string): void {
  try {
    const file = new File(uri);
    if (file.exists) file.delete();
  } catch {}
}

/** 만들어 둔 것이 없을 때 — 만들고 바로 튼다. */
export async function speak(text: string, preset?: string, options: { speed?: number; scriptId?: string; lang?: string } = {}): Promise<void> {
  stop();
  const epoch = playbackEpoch;
  // 차례를 기다리는 동안 멈춤(줄 넘김·화면 떠남)이 있었으면 만들지도 않는다 — 어차피 틀지 않는다.
  const uri = await synthesize(text, options.scriptId ?? 'adhoc', preset, { ...options, isStale: () => epoch !== playbackEpoch });
  if (uri && epoch === playbackEpoch) await play(uri);
}

/**
 * 이 대본의 미리 만들기 큐. 만드는 일은 엔진이 하고, 순서와 취소는 큐가 본다 (SOMA-547).
 *
 * @param cloud 서버 음성을 받는 일. 주면 서버 음성이 먼저고, 못 받은 줄만 기기에서 만든다.
 */
export function createQueueFor(scriptId: string, cloud?: (line: SpeechLine) => Promise<string>): SpeechQueue {
  let cloudBlocked = false;
  // 서버가 만들 수 없다고 답한 줄. 큐는 줄이 넘어갈 때마다 못 만든 줄을 다시 잡으므로 여기서 막는다(SOMA-792).
  const skipped = new Set<string>();
  return createSpeechQueue({
    synthesize: async (line, key) => {
      if (cloud && !cloudBlocked && !skipped.has(key)) {
        try {
          return await cloud(line);
        } catch (error) {
          if (shouldStopCloudVoiceForSession(error as CloudVoiceError)) cloudBlocked = true;
          if (shouldSkipCloudVoiceForLine(error as CloudVoiceError)) skipped.add(key);
          if (!isReady()) throw error;
        }
      }
      const uri = await synthesize(line.text, scriptId, line.preset, { lang: line.lang });
      if (!uri) throw new Error('빈 문장');
      return uri;
    },
    variant: activeVariant(),
    steps: STEPS,
    speed: 1,
  });
}

/** 배역 화면의 미리 듣기 — 짧은 예문을 그 프리셋으로. */
export function preview(preset: string): Promise<void> {
  const sample = currentLanguage() === 'ko' ? '안녕하세요, 이 목소리로 읽어 드릴게요.' : 'Hello, I will read the lines in this voice.';
  return speak(sample, preset);
}

export function stop() {
  playbackEpoch += 1;
  const current = player;
  player = null;
  finishPlayback?.();
  disposeAudioPlayer(current);
}

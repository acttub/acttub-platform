import { AppState } from 'react-native';

import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { loadCloudVoiceEnabled, shouldUseCloudVoice } from '@/lib/reading/cloud-voice';
import { exampleVoicesMatch, type ExampleAudio } from '@/lib/reading/example-audio';
import { exampleLineUri, loadExampleAudio, prefetchExampleLines } from '@/lib/reading/example-audio-runtime';
import { speechLocaleFor } from '@/lib/reading/line-language';
import { currentNetworkType } from '@/lib/reading/network';
import { voicedParts } from '@/lib/reading/play-state';
import { turnSpan, type RunState } from '@/lib/reading/session-run';
import { activeVariant, missingModelBytes, removeDownloadedAssets } from '@/lib/reading/tts/assets';
import { hasDeviceVoice, speakWithDevice } from '@/lib/reading/tts/device-voice';
import type { VoiceProgress } from '@/lib/reading/tts/download-progress';
import * as tts from '@/lib/reading/tts/engine';
import type { SpeechLine } from '@/lib/reading/tts/prefetch';
import { playbackFailureFields, voiceErrorKind, type VoiceErrorKind } from '@/lib/reading/tts/voice-errors';
import type { DialogueLine, ScriptLine } from '@/lib/reading/types';
import { choosePartnerVoice, markModelLoadEnded, markModelLoadStarted, readAppVoiceSupport, type PartnerVoiceEngine } from '@/lib/reading/voice-capability';
import { modelDownloadPrompt } from '@/lib/reading/voice-policy';

/** 리딩 한 회차의 상대 목소리 — 무엇으로 읽을지 고르고(preparePartnerVoice), 상대 차례 하나를 읽는다(readPartnerTurn). */
export type PartnerVoice = {
  engine: PartnerVoiceEngine;
  /** 기기 기본 목소리가 있다 — 고른 목소리로 못 읽는 줄이 여기로 간다. */
  deviceVoice: boolean;
  /**
   * 예시 대본의 미리 만든 음성(engine 'example'). signatures 는 고른 때의 줄(배역·글) — 리딩 중 줄을 고치면 음성과 글이 달라져 그 줄은
   * 기기 목소리로 읽는다.
   */
  example: { audio: ExampleAudio; signatures: Map<string, string> } | null;
  /** 서버가 지금 쓰는 음성 모델(engine 'cloud'). */
  cloudModel?: string;
};

export type VoiceSetup =
  | { kind: 'ready'; voice: PartnerVoice }
  /** 앱 목소리를 못 쓰는 기기의 처음 한 번 안내(R9.7). */
  | { kind: 'voice_unsupported'; voice: PartnerVoice }
  /** voice 는 「기기 목소리로 시작」을 골랐을 때 쓸 것이다. */
  | { kind: 'voice_failed'; voice: PartnerVoice; failure: { kind: VoiceErrorKind; neededBytes?: number } };

/** 준비하는 동안 화면이 할 일. */
export type VoicePrompts = {
  /** 모델을 받아도 되는지 묻는다. */
  askDownload: (sizeLabel: string) => Promise<boolean>;
  onProgress: (progress: VoiceProgress | null) => void;
  /** 이번은 Pro 목소리로 읽어 주고 다음부터는 Pro 만 쓴다(SOMA-917). */
  onProOnly: () => void;
};

type PresetFor = (role: string) => string;

function signatureOf(line: ScriptLine | undefined): string {
  return line?.type === 'dialogue' ? `${line.role}\n${line.text}` : '';
}

/** 구간의 상대 대사(줄 번호). */
function partnerLines(run: RunState): number[] {
  const out: number[] = [];
  for (let i = run.startIndex; i <= run.endIndex; i++) {
    const line = run.lines[i];
    if (line?.type === 'dialogue' && !run.myRoles.includes(line.role)) out.push(i);
  }
  return out;
}

export function hasPartnerLines(run: RunState): boolean {
  return partnerLines(run).length > 0;
}

/** 줄 하나를 소리 낼 조각들. 미리 만들기와 읽기가 같은 음성을 가리키도록 여기서만 짓는다. */
export function speechLinesOf(run: RunState, index: number, presetFor: PresetFor): SpeechLine[] {
  const line = run.lines[index] as DialogueLine;
  return voicedParts(line).map((part) => ({ ...part, preset: presetFor(line.role), lineId: run.lineIds[index] }));
}

/** 목소리를 고르고 준비한다. 화면을 떠났으면(gone) null. */
export async function preparePartnerVoice(input: VoicePrompts & {
  run: RunState;
  scriptId: string;
  sessionId: string;
  presetFor: PresetFor;
  readsDirections: boolean;
  gone: () => boolean;
  /** 앱 목소리로 첫 줄을 만들어 둔다. */
  warmUp: (voice: PartnerVoice) => Promise<void>;
}): Promise<VoiceSetup | null> {
  const { run, presetFor, gone } = input;
  const partners = partnerLines(run);
  // 모든 배역이 내 배역이면 상대 대사가 없어 목소리를 준비하지 않는다. 지문 읽어 주기(SOMA-1117)는 그래도 기기 목소리를 쓴다.
  if (partners.length === 0) {
    const deviceVoice = input.readsDirections && (await hasDeviceVoice());
    return gone() ? null : { kind: 'ready', voice: { engine: 'supertonic', deviceVoice, example: null } };
  }
  // 예시 대본인지는 서버가 안다(입력 경로 sample 은 짐작일 뿐) — 임시 주소라 시작할 때마다 새로 받는다.
  const [cloudEnabled, cloudStatus, support, deviceVoice, example] = await Promise.all([
    loadCloudVoiceEnabled(),
    api.getCloudVoiceStatus({ sessionId: input.sessionId }).catch(() => null),
    readAppVoiceSupport(),
    hasDeviceVoice(),
    loadExampleAudio(input.scriptId, { fresh: true }),
  ]);
  if (gone()) return null;
  if (cloudStatus?.pro_only) input.onProOnly();
  const voiceOf = (engine: PartnerVoiceEngine): PartnerVoice => ({ engine, deviceVoice, example: null });
  const fallback = voiceOf(choosePartnerVoice({ cloud: false, appVoice: false, deviceVoice }));
  const dialogue = (i: number) => run.lines[i] as DialogueLine;

  // 이번 회차에 서버 음성으로 만들 상대 대사 수 — 남은 한도로 끝까지 못 읽으면 서버 음성을 쓰지 않는다(SOMA-912).
  const ahead = partners.filter((i) => i >= run.index);
  const toMake = new Set(ahead.flatMap((i) => speechLinesOf(run, i, presetFor).map((line) => `${line.preset}\u0000${line.text}`)));
  if (shouldUseCloudVoice({ enabled: cloudEnabled, status: cloudStatus, lines: toMake.size })) {
    return { kind: 'ready', voice: { ...voiceOf('cloud'), cloudModel: cloudStatus?.voice_model } };
  }

  // 예시 대본이고 상대역 목소리를 바꾸지 않았으면 미리 만든 서버 음성으로 읽는다 — 모델을 받지도 묻지도 않는다.
  // 음성이 없는 줄은 기기 목소리로 읽는다(모델로 가지 않는다). 목소리를 바꿨으면 아래 보통 길이다.
  if (example && exampleVoicesMatch(example, Object.fromEntries(partners.map((i) => [dialogue(i).role, presetFor(dialogue(i).role)])))) {
    void prefetchExampleLines(example, ahead.map((i) => run.lineIds[i]), gone);
    const signatures = new Map(run.lineIds.map((id, i) => [id, signatureOf(run.lines[i])]));
    return { kind: 'ready', voice: { engine: 'example', deviceVoice, example: { audio: example, signatures } } };
  }
  if (support.unsupported) return { kind: support.noticed ? 'ready' : 'voice_unsupported', voice: fallback };

  // 서버에 작은 묶음이 없으면 준비가 원본으로 바꾸고 실패한다(activeVariant) — 크기가 다르니 남은 양부터 다시 따져 묻는다.
  for (;;) {
    const variant = activeVariant();
    // 받아 둔 만큼은 빼고 남은 양으로 판단한다 — 다 받아 둔 기기는 이동통신이어도 묻지 않고, Wi-Fi 미리 받기가
    // 중간에 끊긴 기기에는 남은 양만 묻는다(SOMA-772).
    const missing = missingModelBytes(variant);
    if (missing > 0) {
      const prompt = modelDownloadPrompt({ assetsPresent: false, networkType: await currentNetworkType(), bytes: missing });
      // 받지 않으면 이 회차는 기기 기본 목소리로 읽고, 다음에 다시 물어본다(플래그를 남기지 않는다).
      if (prompt.ask && !(await input.askDownload(prompt.sizeLabel))) return { kind: 'ready', voice: fallback };
    }
    input.onProgress(null);
    try {
      await tts.ensureReady((progress) => {
        // 불러오는 중에 앱이 꺼지면 다음 실행이 이 표시로 알아챈다(voice-capability). 이 화면에서 시작한 불러오기만
        // 센다 — 배경 미리 받기 중에 사용자가 앱을 끄는 것까지 꺼짐으로 보지 않으려고.
        // 화면을 떠난 뒤에도 불러오기는 이어지므로 끝 표시는 화면과 상관없이 남긴다 — 안 남기면 다음 실행이 꺼진 것으로 센다.
        if (progress.phase === 'load') void markModelLoadStarted();
        if (progress.phase === 'ready') void markModelLoadEnded('ready');
        if (!gone()) input.onProgress(progress);
      });
      if (gone()) return null;
      const voice = voiceOf('supertonic');
      await input.warmUp(voice);
      return gone() ? null : { kind: 'ready', voice };
    } catch (e) {
      // 원문(메시지·경로)은 보내지 않는다 — 종류만(SOMA-494).
      const kind = voiceErrorKind(e);
      const unsupported = await markModelLoadEnded(kind === 'model_load' ? 'broken' : 'stopped');
      if (activeVariant() !== variant) {
        if (gone()) return null;
        continue;
      }
      logEvent('reading_voice_failed', { kind });
      if (unsupported) {
        removeDownloadedAssets('fp32');
        removeDownloadedAssets('fp16');
      }
      if (gone()) return null;
      if (unsupported) return { kind: 'voice_unsupported', voice: fallback };
      const neededBytes = (e as { neededBytes?: unknown } | null)?.neededBytes;
      return { kind: 'voice_failed', voice: fallback, failure: { kind, neededBytes: typeof neededBytes === 'number' ? neededBytes : undefined } };
    }
  }
}

/**
 * 상대 차례 하나를 읽는다. 묶인 대사(SOMA-806)는 줄들을 끊지 않고 이어 읽는다. 다 읽었으면 true, 소리 낼 길이 없어 글로 보이고 버튼을
 * 기다리면 false — 소리 없이 넘기면 대사가 씹힌 것처럼 들린다(11/5 문의).
 *
 * 멈춤(일시정지·배경)이 끊은 재생은 끝난 것으로 돌아온다. stale 이면 남은 조각·대체 목소리를 읽지 않는다. 이어서가 그 줄을 처음부터 같은
 * 목소리로 다시 읽는다(SOMA-1062).
 */
export async function readPartnerTurn(input: {
  run: RunState;
  scriptId: string;
  voice: PartnerVoice;
  presetFor: PresetFor;
  /** 지금 줄부터 미리 만드는 큐. */
  queue: () => tts.SpeechQueueHandle;
  stale: () => boolean;
  /** 이 줄을 실제로 내는 목소리를 알린다. */
  onVoice: (engine: PartnerVoiceEngine) => void;
  /** 서버 음성을 못 받아 기기 기본 목소리로 읽는다. */
  onCloudFallback: () => void;
  /** 마지막으로 마이크를 못 연 때 — 재생 실패 기록에 싣는다(SOMA-1062). */
  micFailedAt: () => number | null;
}): Promise<boolean> {
  const { run, voice, stale, onVoice } = input;
  const { engine, deviceVoice } = voice;
  const { start, end } = turnSpan(run);
  const partsOf = (i: number) => speechLinesOf(run, i, input.presetFor);

  const readWithDevice = async (parts: SpeechLine[]): Promise<boolean> => {
    onVoice(deviceVoice ? 'device_voice' : 'text_only');
    if (!deviceVoice) return false;
    for (const { text, preset, lang } of parts) {
      if (stale()) return true;
      await speakWithDevice(text, preset, { locale: speechLocaleFor(lang) });
    }
    return true;
  };

  /** 저장해 둔 소리를 튼다. 틀지 못했으면 false — 그 파일은 지워 다음에 다시 받거나 만든다(SOMA-906). */
  const playSaved = async (uri: string): Promise<boolean> => {
    try {
      await tts.play(uri);
      return true;
    } catch (e) {
      // 원인을 가르려고 어느 경우인지·문구·앱이 화면 밖이었는지·직전 마이크 실패를 싣는다(SOMA-1062).
      const micFailed = input.micFailedAt();
      logEvent('reading_line_voice_failed', {
        engine,
        kind: voiceErrorKind(e),
        ...playbackFailureFields(e),
        app_state: String(AppState.currentState),
        ...(micFailed !== null ? { mic_failed_ms_ago: Date.now() - micFailed } : {}),
      });
      tts.discardSpeechFile(uri);
      return false;
    }
  };

  /**
   * 서버 음성을 못 쓴 조각(받지 못함·틀지 못함) — 앱 목소리가 이미 준비돼 있으면 같은 프리셋으로 읽어 그 배역 목소리가 중간에 바뀌지
   * 않게 한다(SOMA-937, Play 리뷰 「한 캐릭터를 중간중간 다른 성우가 읽음」). 준비돼 있지 않을 때만 기기 기본 목소리다.
   */
  const readWithoutCloud = async (part: SpeechLine, reason: 'missing' | 'play_failed'): Promise<boolean> => {
    const to = tts.isReady() ? 'supertonic' : deviceVoice ? 'device_voice' : 'text_only';
    logEvent('reading_line_voice_fallback', { engine, to, reason });
    if (to === 'supertonic') {
      onVoice('supertonic');
      await tts.speak(part.text, part.preset, { scriptId: input.scriptId, lang: part.lang });
      return true;
    }
    if (reason === 'missing' && deviceVoice) input.onCloudFallback();
    return readWithDevice([part]);
  };

  if (engine === 'text_only') {
    onVoice('text_only');
    return false;
  }
  const lines = Array.from({ length: end - start + 1 }, (_, k) => start + k);
  const parts = lines.flatMap(partsOf);
  let at = 0;
  try {
    // 예시 음성은 줄마다 하나다. 음성이 없거나 받지 못했거나 틀지 못했거나 리딩 중 고친 줄은 기기 목소리.
    for (const i of engine === 'example' ? lines : []) {
      const id = run.lineIds[i];
      const audio = voice.example && voice.example.signatures.get(id) === signatureOf(run.lines[i]) ? voice.example.audio : null;
      const uri = audio?.lines.has(id) ? await exampleLineUri(audio, id).catch(() => null) : null;
      if (stale()) return true;
      if (uri) onVoice('example');
      if (uri && (await playSaved(uri))) continue;
      if (stale()) return true;
      if (!(await readWithDevice(partsOf(i)))) return false;
    }
    if (engine === 'example') return true;
    for (; at < parts.length; at++) {
      const part = parts[at];
      if (stale()) return true;
      if (engine === 'device_voice') {
        if (!(await readWithDevice([part]))) return false;
        continue;
      }
      // 큐가 아직 못 만든 줄(건너뛰기·앞 줄 실패)은 기기 목소리로 바로 넘기지 않고 이 엔진으로 지금 만든다 — 같은 배역을
      // 다른 목소리가 중간중간 읽지 않게(SOMA-912). 앱 목소리는 아래 tts.speak 가 같은 일을 한다.
      const queue = input.queue();
      let ready = await queue.take(part);
      if (!ready && engine === 'cloud' && !stale()) ready = await queue.make(part);
      if (stale()) return true;
      if (ready) {
        onVoice(engine);
        if (await playSaved(ready)) continue;
        // 지운 파일을 큐가 기억하면 같은 대사가 다시 나올 때 또 꺼내 틀다 실패한다(11/5 문의).
        queue.forget(ready);
        if (stale()) return true;
        if (!(await (engine === 'cloud' ? readWithoutCloud(part, 'play_failed') : readWithDevice([part])))) return false;
      } else if (engine === 'cloud') {
        if (!(await readWithoutCloud(part, 'missing'))) return false;
      } else {
        onVoice('supertonic');
        await tts.speak(part.text, part.preset, { scriptId: input.scriptId, lang: part.lang });
      }
    }
    return true;
  } catch (e) {
    // 앱 목소리로 못 읽은 줄은 남은 조각을 기기 목소리로 읽는다 — 기록만 남기고 넘기면 그 대사가 씹혔다(11/5 문의
    // 「인원이 많은 대본에서 한 줄이 씹힘」). 기기 목소리마저 못 읽으면 다음 줄로 넘긴다.
    logEvent('reading_line_voice_failed', { engine, kind: voiceErrorKind(e), to: deviceVoice ? 'device_voice' : 'text_only' });
    if (stale()) return true;
    return readWithDevice(parts.slice(at)).catch(() => true);
  }
}

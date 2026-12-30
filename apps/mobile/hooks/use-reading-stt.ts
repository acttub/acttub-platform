import { Paths } from 'expo-file-system';
import { ExpoSpeechRecognitionModule, useSpeechRecognitionEvent } from 'expo-speech-recognition';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Platform } from 'react-native';

import { deleteDeviceFile } from '@/lib/account-files';
import { logEvent } from '@/lib/analytics';
import { speechLocale } from '@/lib/i18n';
import { READING_STT_IOS_CATEGORY } from '@/lib/reading/ios-audio';
import { restorePlaybackAudio } from '@/lib/reading/ios-audio-restore';
import { sttPolicy, type SttPolicy } from '@/lib/reading/stt-policy';
import { AUDIOEND_WAIT_MS, createRecordingTracker } from '@/lib/reading/stt-recordings';
import { STT_FINISH_MAX_MS } from '@/lib/reading/turn-close';
import { EMPTY_TRANSCRIPT, addResult, transcriptText, type SttTranscript } from '@/lib/reading/stt-transcript';
import { getAppConfig } from '@/lib/app-config';
import { logAdvance } from '@/lib/reading/advance-log';
import { VAD_TICK_MS, currentVad, createSilenceDetector, createVolumeFeed, type VadEvent } from '@/lib/reading/vad';

/**
 * 플랫폼 STT(reading.session · reading.memorization). 쓸 수 있고 권한이 있으면 켠다. 기기 안 인식만 요구하지 않는다 —
 * 기기 안 한국어 인식기가 소리를 받고도 결과를 주지 않아 리딩이 통째로 멈춘 일이 있었다(SOMA-741). 그래서 말소리는
 * OS 음성 인식 제공자가 처리할 수 있다. 결과 글은 대조에 쓰고 녹음 행의 전사로 남긴다.
 *
 * 인식기가 마이크를 열고 있는 동안은 녹음기와 다투지 않도록 인식기의 음량 이벤트로 침묵을 감지한다. 일반 인식기는 음량을
 * 주지 않기도 해서, 인식기가 알린 말 끝(speechend)도 침묵으로 친다. 아이폰 인식기는 말 끝을 알리지 않아 결과가 끊긴 때를
 * 말 끝으로 본다(SOMA-801).
 */
const VOLUME_INTERVAL_MS = 50;
/**
 * 아직 받아쓴 글이 없는데 인식기가 「말 없음」으로 스스로 끝나면 차례가 열려 있는 동안 다시 듣는 최대 횟수.
 * 안드로이드 인식기는 대사를 읽기 전 침묵이 몇 초 이어지면 no-speech 로 끝나는데, 그 뒤 녹음기로만 넘기면
 * 배우가 실제로 읽은 말이 받아쓰이지 않는다(10/26 빈 받아쓰기 90건 중 약 40건이 소리 있음).
 */
export const STT_RESTART_MAX = 3;
const RESTARTABLE_ERRORS = new Set(['no-speech', 'speech-timeout']);

/** 인식기의 음량(-2~10, 0 아래는 들리지 않음)을 침묵 감지기가 아는 0~1 로. 실기기에서 맞춰 볼 근사값이다. */
export function sttVolumeToRms(value: number): number {
  return value > 0 ? Math.min(1, 0.015 + value * 0.05) : 0;
}

export async function detectSttPolicy(): Promise<SttPolicy> {
  try {
    const available = ExpoSpeechRecognitionModule.isRecognitionAvailable();
    let permission: 'granted' | 'denied' | 'undetermined' = 'undetermined';
    const current = await ExpoSpeechRecognitionModule.getPermissionsAsync();
    if (current.granted) permission = 'granted';
    else if (current.canAskAgain) permission = (await ExpoSpeechRecognitionModule.requestPermissionsAsync()).granted ? 'granted' : 'denied';
    else permission = 'denied';
    return sttPolicy({ available, permission });
  } catch {
    return { kind: 'typing', reason: 'unavailable' };
  }
}

/**
 * onEnd 는 finish·abort 없이 인식기가 스스로 끝났을 때(오래 쉼·시간 한도·오류) 한 번 온다 — 독백은 끊지 않고 이어 들어야 해서
 * 새로 듣기 시작한다(SOMA-597). 그때까지 받아쓴 글과 녹음은 남아 있다.
 */
type SttCallbacks = { onEvent: (event: VadEvent) => void; onInterim: (text: string) => void; onEnd?: () => void };

export type SttHandle = {
  /**
   * 듣기 시작. 침묵 감지 사건과 중간 인식 결과를 알린다. persist 면 인식기가 들은 소리를 파일로 남긴다 —
   * 녹음이 켜진 회차의 내 차례 녹음 파일이다(녹음기를 따로 열지 않는다, 조정자 결정). locale 은 그 줄의 말의 지역 코드다
   * (SOMA-751, line-language.speechLocaleFor). 없으면 앱 표시 언어.
   */
  start: (callbacks: SttCallbacks, options?: { persist?: boolean; locale?: string }) => boolean;
  /** 듣기를 끝내고 최종 글을 받는다. 못 알아들었으면 빈 글. */
  finish: () => Promise<string>;
  abort: () => void;
  /**
   * finish·abort 뒤 이 줄의 녹음을 떼어 낸다(동기로 불러야 다음 줄과 섞이지 않는다). 인식기는 audioend 뒤에야 파일을
   * 다 쓰므로 그때(최대 1.5초) 파일 uri 로 끝나고, 없으면 null. 기다리는 동안 다음 줄로 넘어가도 된다(SOMA-631).
   */
  detachRecording: () => Promise<string | null>;
  /** 이 기기에서 인식기가 들은 소리를 파일로 남길 수 있는가(Android 13+·iOS). */
  canPersist: () => boolean;
  /**
   * 이번 듣기에서 인식기가 오류를 냈거나, 받아쓴 글 없이 끝났는가(start 마다 초기화). 참이면 글자 수 대조를 믿을 수 없으니
   * 침묵만으로 넘긴다(SOMA-804).
   */
  failed: () => boolean;
};

/** 인식기 녹음 지원 여부. 안 되는 기기에서 persist 를 켜면 소리 없는 파일이 남는다. */
export function sttCanPersist(): boolean {
  try {
    return ExpoSpeechRecognitionModule.supportsRecording();
  } catch {
    return false;
  }
}

export function useReadingStt(): SttHandle {
  const text = useRef('');
  const pieces = useRef<SttTranscript>(EMPTY_TRANSCRIPT);
  const active = useRef(false);
  const volumeFeed = useRef<ReturnType<typeof createVolumeFeed> | null>(null);
  const ticker = useRef<ReturnType<typeof setInterval> | null>(null);
  const stopTicking = useCallback(() => {
    if (ticker.current) clearInterval(ticker.current);
    ticker.current = null;
    volumeFeed.current = null;
  }, []);
  const callbacks = useRef<SttCallbacks | null>(null);
  const settle = useRef<((text: string) => void) | null>(null);
  const speechEndTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const cancelSpeechEnd = useCallback(() => {
    if (speechEndTimer.current) clearTimeout(speechEndTimer.current);
    speechEndTimer.current = null;
  }, []);
  /** 말 끝을 조금 더 기다렸다가 알린다. 다시 부르면 처음부터 다시 잰다. source 는 기록용(무엇이 말 끝을 걸었나). */
  const armSpeechEnd = useCallback((source: 'result' | 'speechend') => {
    if (speechEndTimer.current) clearTimeout(speechEndTimer.current);
    speechEndTimer.current = setTimeout(() => {
      speechEndTimer.current = null;
      if (!active.current) return;
      logAdvance('speech_end', { source, platform: Platform.OS, chars: text.current.length });
      callbacks.current?.onEvent('speech_end');
    }, getAppConfig().reading.speechEndGraceMs);
  }, []);
  const [recordings] = useState(() => createRecordingTracker());
  /** 이번 듣기에서 인식기가 오류를 냈는가 / 글 없이 끝났는가 / 계측을 이미 보냈는가. */
  const errored = useRef(false);
  const endedEmpty = useRef(false);
  const emptyReported = useRef(false);
  /** 이번 차례의 시작 옵션과 다시 듣기 상태 — 말 없음 오류 뒤 end 에서 같은 옵션으로 다시 켠다. */
  const startOptions = useRef<{ lang: string; persist: boolean }>({ lang: '', persist: false });
  const restartPending = useRef(false);
  const restarts = useRef(0);

  const finishNow = useCallback((value: string) => {
    active.current = false;
    cancelSpeechEnd();
    stopTicking();
    restorePlaybackAudio();
    const resolve = settle.current;
    settle.current = null;
    resolve?.(value);
  }, [cancelSpeechEnd, stopTicking]);

  useSpeechRecognitionEvent('result', (event) => {
    if (!active.current) return;
    // 조각마다 덮어쓰면 긴 대사의 뒷부분만 남는다 — 앞 조각에 이어 붙인다(SOMA-606).
    const transcript = event.results[0]?.transcript?.trim() ?? '';
    pieces.current = addResult(pieces.current, transcript, !!event.isFinal);
    const whole = transcriptText(pieces.current);
    if (whole && whole !== text.current) {
      text.current = whole;
      callbacks.current?.onInterim(whole);
    }
    // 아이폰 인식기는 말 끝(speechend)을 주지 않고, 음량은 최댓값 기준이라 방 소음에도 「소리 있음」이 되어 침묵을 못 잰다
    // (SOMA-801). 안드로이드도 말 끝 신호가 받아쓴 글보다 먼저 오면 버려지고, 방 소음이 있으면 음량으로 침묵을 못 재서
    // 녹음은 되는데 줄이 멈췄다(SOMA-1037). 그래서 두 플랫폼 모두 받아쓴 글이 있는 결과가 끊기고 조금 지나면 말 끝으로
    // 본다 — 말하는 동안은 중간 결과가 계속 와서 다시 잰다. 글이 기준에 모자라면 진행 쪽이 계속 듣는다(lib/reading/play-state).
    if (whole) armSpeechEnd('result');
    // 멈춘 뒤 첫 확정에서 끝내지 않는다 — 앞 구간 확정(Android 구간 인식·iOS 18)이 마지막 구간보다 먼저 올 수 있어서다.
    // 두 플랫폼 모두 마지막 결과 뒤에 end 를 준다(SOMA-646).
  });
  useSpeechRecognitionEvent('volumechange', (event) => {
    if (!active.current) return;
    volumeFeed.current?.volume(sttVolumeToRms(event.value));
  });
  // 일반 인식기는 음량 이벤트를 주지 않기도 한다 — 인식기가 알린 말 시작·끝도 침묵 감지에 넘긴다(SOMA-741).
  // 받아쓴 글이 없는 말 끝(잡음)으로는 넘기지 않는다.
  // 인식기의 말 끝은 말이 멈추고 0.5초쯤 뒤에 와서 바로 넘기면 대사 중간의 사이에도 넘어간다 — 조금 더 기다렸다가
  // 넘기고, 그사이 다시 말하기 시작하면 취소한다(말 끝 뒤에 오는 마지막 결과로는 취소하지 않는다). 음량 감지(1.8초 침묵)와 비슷하게 맞춘다.
  useSpeechRecognitionEvent('speechstart', () => {
    cancelSpeechEnd();
    if (active.current) callbacks.current?.onEvent('speech_start');
  });
  useSpeechRecognitionEvent('speechend', () => {
    if (!active.current) return;
    // 글보다 먼저 온 말 끝은 여기서 걸지 않는다 — 글이 오면 위 result 가 말 끝을 건다(SOMA-1037).
    if (!text.current.trim()) {
      logAdvance('speechend_before_text', { platform: Platform.OS });
      return;
    }
    armSpeechEnd('speechend');
  });
  // 독백을 읽다 나가면 화면이 내려간 뒤에 파일이 다 써진다 — 떼어 낸 녹음이 기다리는 동안은 화면이 없어도 듣는다.
  useEffect(() => {
    const sub = ExpoSpeechRecognitionModule.addListener('audioend', (event) => recordings.audioEnd(event?.uri));
    return () => void setTimeout(() => sub.remove(), STT_FINISH_MAX_MS + AUDIOEND_WAIT_MS);
  }, [recordings]);
  const ended = useCallback(() => {
    const unasked = active.current && !settle.current;
    if ((active.current || settle.current) && !text.current.trim()) {
      endedEmpty.current = true;
      // 녹음은 했는데 받아쓴 글이 하나도 없는 차례 — 한 번만(오류로 이미 보냈으면 건너뛴다).
      if (!emptyReported.current && !errored.current) {
        emptyReported.current = true;
        logEvent('reading_stt_empty_turn', { platform: Platform.OS });
      }
    }
    if (active.current || settle.current) finishNow(text.current);
    if (unasked) callbacks.current?.onEnd?.();
  }, [finishNow]);
  const startRecognizer = useCallback((lang: string, persist: boolean) => {
    ExpoSpeechRecognitionModule.start({
      lang,
      interimResults: true,
      continuous: true,
      requiresOnDeviceRecognition: false,
      volumeChangeEventOptions: { enabled: true, intervalMillis: VOLUME_INTERVAL_MS },
      // 기본(measurement)은 iOS 재생·녹음 소리를 크게 줄인다 — 일반 모드로 켠다(SOMA-710).
      iosCategory: READING_STT_IOS_CATEGORY,
      ...(persist
        ? { recordingOptions: { persist: true, outputDirectory: Paths.cache.uri, outputFileName: `reading-line-${Date.now()}.wav` } }
        : {}),
    });
  }, []);
  /**
   * 말 없음으로 끝난 인식기를 같은 차례 안에서 다시 켠다. 오류 뒤 네이티브가 정리를 마치고 보내는 end 에서 부른다 —
   * 그 전에 켜면 앞 세션의 end 가 새 듣기를 끝내 버린다. 앞 조각 파일은 침묵뿐이라 지운다.
   */
  const restart = useCallback((): boolean => {
    if (!active.current || settle.current) return false;
    const silent = recordings.discard();
    if (silent) void deleteDeviceFile(silent).catch(() => undefined);
    const { lang, persist } = startOptions.current;
    recordings.begin(persist);
    try {
      startRecognizer(lang, persist);
      return true;
    } catch {
      recordings.discard();
      return false;
    }
  }, [recordings, startRecognizer]);
  useSpeechRecognitionEvent('end', () => {
    if (restartPending.current) {
      restartPending.current = false;
      if (restart()) return;
    }
    ended();
  });
  useSpeechRecognitionEvent('error', (event) => {
    const code = String(event?.error ?? 'unknown').slice(0, 40);
    // 받아쓴 글이 아직 없고 차례가 열려 있으면 말 없음은 실패가 아니다 — end 를 기다렸다가 다시 듣는다.
    if (active.current && !settle.current && !text.current.trim() && RESTARTABLE_ERRORS.has(code) && restarts.current < STT_RESTART_MAX) {
      restarts.current += 1;
      restartPending.current = true;
      logEvent('reading_stt_restart', { code, attempt: restarts.current, platform: Platform.OS });
      return;
    }
    // 오류 코드와 짧은 메시지만 보낸다 — 받아쓴 글은 보내지 않는다.
    if (active.current || settle.current) {
      errored.current = true;
      emptyReported.current = true;
      logEvent('reading_stt_error', {
        code,
        message: String(event?.message ?? '').slice(0, 120),
        platform: Platform.OS,
        had_text: !!text.current.trim(),
      });
    }
    ended();
  });

  const start = useCallback<SttHandle['start']>((next, options) => {
    text.current = '';
    pieces.current = EMPTY_TRANSCRIPT;
    errored.current = false;
    endedEmpty.current = false;
    emptyReported.current = false;
    restartPending.current = false;
    restarts.current = 0;
    const persist = !!options?.persist && sttCanPersist();
    const lang = options?.locale ?? speechLocale();
    startOptions.current = { lang, persist };
    recordings.begin(persist);
    callbacks.current = next;
    stopTicking();
    volumeFeed.current = createVolumeFeed(createSilenceDetector(currentVad(), Date.now()), (vad) => callbacks.current?.onEvent(vad));
    ticker.current = setInterval(() => volumeFeed.current?.tick(), VAD_TICK_MS);
    try {
      startRecognizer(lang, persist);
      active.current = true;
      return true;
    } catch {
      active.current = false;
      stopTicking();
      recordings.discard();
      return false;
    }
  }, [recordings, startRecognizer, stopTicking]);

  const finish = useCallback((): Promise<string> => {
    if (!active.current) return Promise.resolve(text.current);
    return new Promise((resolve) => {
      settle.current = resolve;
      recordings.stopping();
      try {
        ExpoSpeechRecognitionModule.stop();
      } catch {
        finishNow(text.current);
      }
      // 인식기가 end 를 주지 않아도 여기서 멈춘다.
      setTimeout(() => {
        if (settle.current === resolve) finishNow(text.current);
      }, 2_500);
    });
  }, [finishNow, recordings]);

  const abort = useCallback(() => {
    cancelSpeechEnd();
    // 이미 finish 로 멈춘 듣기는 끊지 않는다 — 떼어 낸 녹음 파일을 인식기가 마저 쓰는 중일 수 있다.
    const listening = active.current || settle.current !== null;
    settle.current = null;
    active.current = false;
    restartPending.current = false;
    stopTicking();
    if (!listening) return;
    // 끊어도 인식기는 쓰던 파일을 audioend 로 알린다 — 떼어 낼 쪽(detachRecording)이 받아 지울 수 있게 기다리는 줄에 세운다.
    recordings.stopping();
    try {
      ExpoSpeechRecognitionModule.abort();
    } catch {}
    restorePlaybackAudio();
  }, [cancelSpeechEnd, recordings, stopTicking]);

  const detachRecording = useCallback((): Promise<string | null> => recordings.detach(), [recordings]);

  const canPersist = useCallback(() => sttCanPersist(), []);

  const failed = useCallback(() => errored.current || endedEmpty.current, []);

  return { start, finish, abort, detachRecording, canPersist, failed };
}

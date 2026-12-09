import { ExpoSpeechRecognitionModule, useSpeechRecognitionEvent } from 'expo-speech-recognition';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Platform } from 'react-native';

import { logEvent } from '@/lib/analytics';
import { spokenCoverage, stableAdvanceDelay } from '@/lib/reading/line-coverage';
import { EMPTY_TRANSCRIPT, addResult, transcriptText, type SttTranscript } from '@/lib/reading/stt-transcript';

/**
 * 촬영 프롬프터 「말하면 넘기기」 — 녹화 중에 내 대사를 말하면 다음 내 대사로 넘긴다(app/record-video).
 * 넘김 규칙은 리딩과 같다: 받아쓴 글이 지금 대사의 기준(advanceCoverage)을 넘긴 채 stableAdvanceMs 동안 새 글이 없으면 넘긴다
 * (lib/reading/line-coverage.stableAdvanceDelay).
 *
 * 영상 녹음이 먼저다. 그래서 리딩 훅(use-reading-stt)을 쓰지 않는다 — 그 훅은 인식이 끝날 때마다 iOS 오디오를 재생 전용
 * (allowsRecording: false, ios-audio-restore)으로 되돌려, 녹화 중에 부르면 카메라 마이크가 끊길 수 있다. 녹음 파일(persist)도
 * 남기지 않는다. 인식기 시작이 실패하거나 말 없음 밖의 오류가 나거나, 안드로이드에서 결과가 한동안 하나도 오지 않으면 끄고
 * onFail 로 알린다 — 화면 누르기·버튼 넘기기는 그대로다.
 */

/**
 * iOS 오디오 세션. 카메라(expo-camera)는 AVAudioSession 을 직접 만지지 않고 AVCaptureSession 이 기본값
 * (automaticallyConfiguresApplicationAudioSession = true)으로 앱 세션을 playAndRecord 로 맞춰 마이크를 쓴다
 * (node_modules/expo-camera/ios/Current/CameraSessionManager.swift 에 AVAudioSession 호출이 없다). 인식기는 시작할 때
 * setCategory + setActive(true) 만 하고 멈출 때 세션을 끄지 않는다(expo-speech-recognition ios/ExpoSpeechRecognizer.swift
 * setupAudioSession). 그래서 같은 playAndRecord 를 주고, 영상 녹화 모드(videoRecording — 카메라 가까운 마이크)와
 * mixWithOthers 로 녹화 세션을 끊지 않게 한다. 기본값(measurement)은 마이크 자동 음량을 꺼 영상 소리가 작아진다(SOMA-710).
 * 블루투스(allowBluetooth)는 넣지 않는다 — 녹화 중 입력이 이어폰 마이크로 바뀔 수 있다. 안드로이드는 이 값을 쓰지 않는다.
 */
export const PROMPT_VOICE_IOS_CATEGORY: {
  category: 'playAndRecord';
  categoryOptions: ('defaultToSpeaker' | 'mixWithOthers')[];
  mode: 'videoRecording';
} = {
  category: 'playAndRecord',
  categoryOptions: ['defaultToSpeaker', 'mixWithOthers'],
  mode: 'videoRecording',
};

/**
 * 안드로이드에서 듣기 시작 뒤 결과가 하나도 오지 않으면 끄는 시간. 안드로이드는 마이크를 한쪽만 받는 일이 많고, 녹화
 * (CAMCORDER)가 먼저 잡고 있으면 인식기 쪽이 무음이 되어 결과가 끝내 오지 않는다.
 */
export const PROMPT_VOICE_SILENT_MS = 8_000;
/** 결과 없이 인식기가 스스로 끝나 다시 켜는 최대 횟수(결과가 오면 다시 센다). 넘으면 끈다. */
const RESTART_MAX = 3;
const RESTARTABLE_ERRORS = new Set(['no-speech', 'speech-timeout']);

/** 스위치를 켤 때 부른다 — 녹화 전에 인식기 권한을 받아 둔다(녹화 중엔 OS 팝업을 띄우지 않는다). */
export async function preparePromptVoice(): Promise<boolean> {
  try {
    if (!ExpoSpeechRecognitionModule.isRecognitionAvailable()) return false;
    const current = await ExpoSpeechRecognitionModule.getPermissionsAsync();
    if (current.granted) return true;
    if (!current.canAskAgain) return false;
    return (await ExpoSpeechRecognitionModule.requestPermissionsAsync()).granted;
  } catch {
    return false;
  }
}

type Options = {
  /** 녹화 중이고 스위치가 켜져 있을 때만 참. 거짓이 되는 즉시 인식기를 멈춘다. */
  active: boolean;
  /** 지금 보이는 내 대사. 바뀌면 그 줄부터 다시 센다. */
  target: string | null;
  locale: string;
  onAdvance: () => void;
  onFail: () => void;
};

/** 지금 대사를 얼마나 말했는지(0~1)를 돌려준다 — 화면의 작은 밑줄. */
export function usePromptVoice({ active, target, locale, onAdvance, onFail }: Options): number {
  const [progress, setProgress] = useState(0);
  const listening = useRef(false);
  const pieces = useRef<SttTranscript>(EMPTY_TRANSCRIPT);
  /** 이번 인식 세션 글에서 지금 줄이 시작하는 자리, 그리고 다시 켜기 전 세션에서 지금 줄에 받아 둔 글. */
  const base = useRef(0);
  const carry = useRef('');
  const heard = useRef(false);
  const restarts = useRef(0);
  const silentTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const stableTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const latest = useRef({ target, locale, onAdvance, onFail });
  latest.current = { target, locale, onAdvance, onFail };

  const clearTimers = useCallback(() => {
    if (silentTimer.current) clearTimeout(silentTimer.current);
    if (stableTimer.current) clearTimeout(stableTimer.current);
    silentTimer.current = null;
    stableTimer.current = null;
  }, []);

  const said = () => carry.current + transcriptText(pieces.current).slice(base.current);

  const stop = useCallback(() => {
    const was = listening.current;
    listening.current = false;
    clearTimers();
    if (!was) return;
    try {
      ExpoSpeechRecognitionModule.abort();
    } catch {}
  }, [clearTimers]);

  const fail = useCallback(
    (code: string) => {
      if (!listening.current) return;
      stop();
      setProgress(0);
      logEvent('scene_prompt_voice_off', { code: code.slice(0, 40), platform: Platform.OS });
      latest.current.onFail();
    },
    [stop],
  );

  const startRecognizer = useCallback(() => {
    ExpoSpeechRecognitionModule.start({
      lang: latest.current.locale,
      interimResults: true,
      continuous: true,
      requiresOnDeviceRecognition: false,
      iosCategory: PROMPT_VOICE_IOS_CATEGORY,
    });
  }, []);

  useEffect(() => {
    if (!active) return;
    listening.current = true;
    pieces.current = EMPTY_TRANSCRIPT;
    base.current = 0;
    carry.current = '';
    heard.current = false;
    restarts.current = 0;
    setProgress(0);
    try {
      startRecognizer();
    } catch {
      fail('start_failed');
      return;
    }
    if (Platform.OS === 'android') {
      silentTimer.current = setTimeout(() => {
        silentTimer.current = null;
        if (!heard.current) fail('no_result');
      }, PROMPT_VOICE_SILENT_MS);
    }
    return stop;
  }, [active, locale, fail, startRecognizer, stop]);

  // 줄이 바뀌면(말·누르기·버튼) 그 줄부터 다시 센다.
  useEffect(() => {
    base.current = transcriptText(pieces.current).length;
    carry.current = '';
    if (stableTimer.current) clearTimeout(stableTimer.current);
    stableTimer.current = null;
    setProgress(0);
  }, [target]);

  useSpeechRecognitionEvent('result', (event) => {
    if (!listening.current) return;
    const before = said();
    pieces.current = addResult(pieces.current, event.results[0]?.transcript?.trim() ?? '', !!event.isFinal);
    const now = said();
    if (!now.trim() || now === before) return;
    heard.current = true;
    restarts.current = 0;
    if (silentTimer.current) clearTimeout(silentTimer.current);
    silentTimer.current = null;
    const line = latest.current.target ?? '';
    setProgress(spokenCoverage(line, now));
    // 새 글이 올 때마다 처음부터 잰다. 기준에 못 미치면 걸지 않는다 — 대사 중간의 사이에 넘어가지 않는다.
    if (stableTimer.current) clearTimeout(stableTimer.current);
    stableTimer.current = null;
    const ms = stableAdvanceDelay(line, now);
    if (ms === null) return;
    stableTimer.current = setTimeout(() => {
      stableTimer.current = null;
      if (listening.current) latest.current.onAdvance();
    }, ms);
  });

  useSpeechRecognitionEvent('error', (event) => {
    if (!listening.current) return;
    const code = String(event?.error ?? 'unknown');
    // 말 없음은 실패가 아니다 — 인식기가 정리를 마치고 보내는 end 에서 다시 켠다.
    if (RESTARTABLE_ERRORS.has(code)) return;
    fail(code);
  });

  // 인식기가 스스로 끝났다(말 없음·오래 쉼) — 녹화 중이면 다시 듣는다. 결과 없이 되풀이되면 끈다.
  useSpeechRecognitionEvent('end', () => {
    if (!listening.current) return;
    restarts.current += 1;
    if (restarts.current > RESTART_MAX) {
      fail('ended');
      return;
    }
    carry.current = said();
    pieces.current = EMPTY_TRANSCRIPT;
    base.current = 0;
    try {
      startRecognizer();
    } catch {
      fail('restart_failed');
    }
  });

  return active ? progress : 0;
}

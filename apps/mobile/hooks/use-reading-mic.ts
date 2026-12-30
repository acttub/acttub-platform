import {
  RecordingPresets,
  getRecordingPermissionsAsync,
  requestRecordingPermissionsAsync,
  useAudioRecorder,
} from 'expo-audio';
import { useCallback, useEffect, useRef } from 'react';
import { Platform } from 'react-native';

import { createSilenceDetector, currentVad, meteringToRms, type SilenceDetector, type VadEvent } from '@/lib/reading/vad';

/**
 * 내 차례의 마이크 — 녹음기의 미터링(dBFS)만 침묵 감지기에 넣는다(reading.session). 소리 자체는 이 훅
 * 밖으로 나가지 않는다. 녹음 파일은 stop() 이 돌려주므로 줄 단위 녹음(reading.recording)이 그대로 쓸 수 있다.
 */
const TICK_MS = 50;
const recordingOptions = { ...RecordingPresets.HIGH_QUALITY, isMeteringEnabled: true };

export type MicHandle = ReturnType<typeof useReadingMic>;

/** 마이크 권한 상태 — ask 는 OS 창으로 물을 수 있음, blocked 는 다시 물을 수 없어 설정에서 켜야 함. */
export type MicPermission = 'granted' | 'ask' | 'blocked';

/** 묻지 않고 지금 상태만 본다(SOMA-772). */
export async function micPermissionState(): Promise<MicPermission> {
  try {
    const current = await getRecordingPermissionsAsync();
    if (current.granted) return 'granted';
    // 안드로이드의 조회 canAskAgain 은 「이번만 허용」이 끝난 뒤에도 false 라 믿지 않는다 — 시작 버튼에서 실제로 물어 본다.
    if (Platform.OS === 'android') return 'ask';
    return current.canAskAgain ? 'ask' : 'blocked';
  } catch {
    return 'ask';
  }
}

/**
 * 연습 시작 버튼에서 부른다(SOMA-772) — 물을 수 있으면 OS 창을 띄운다. denied 는 방금 거절(다음에 또 물을 수 있음),
 * blocked 는 다시 물을 수 없어 설정으로 보내야 한다.
 */
export async function requestMicPermission(): Promise<'granted' | 'denied' | 'blocked'> {
  try {
    const current = await getRecordingPermissionsAsync();
    if (current.granted) return 'granted';
    // 안드로이드 「이번만 허용」이 끝나면 canAskAgain=false 여도 OS 창이 다시 뜬다. 정말 막혔으면 창 없이 blocked 가 된다.
    const asked = await requestRecordingPermissionsAsync();
    if (asked.granted) return 'granted';
    return asked.canAskAgain ? 'denied' : 'blocked';
  } catch {
    return 'denied';
  }
}

type Recorder = ReturnType<typeof useAudioRecorder>;

function readStatus(recorder: Recorder) {
  try {
    return recorder.getStatus();
  } catch {
    return undefined;
  }
}

async function stopRecording(recorder: Recorder) {
  const durationMs = readStatus(recorder)?.durationMillis ?? 0;
  try {
    await recorder.stop();
    return { uri: recorder.uri ?? null, durationMs };
  } catch {
    return { uri: null, durationMs };
  }
}

export function useReadingMic() {
  const recorder = useAudioRecorder(recordingOptions);
  const timer = useRef<ReturnType<typeof setInterval> | null>(null);
  const detector = useRef<SilenceDetector | null>(null);
  /** 여닫기의 번호 — 여는 데는 시간이 걸려, 다 열렸을 때 번호가 다르면 그사이 닫혔거나 새로 열린 것이다. */
  const turn = useRef(0);
  /** 앞의 여닫기. 녹음기가 하나라 겹쳐 준비하면 안드로이드는 오류를 낸다. */
  const busy = useRef<Promise<unknown>>(Promise.resolve());

  const close = useCallback(() => {
    if (timer.current) clearInterval(timer.current);
    timer.current = null;
    if (!detector.current) return Promise.resolve(null);
    detector.current = null;
    return stopRecording(recorder);
  }, [recorder]);

  const stop = useCallback(() => {
    turn.current += 1;
    const closing = close();
    busy.current = Promise.all([busy.current, closing]);
    return closing;
  }, [close]);

  const open = useCallback(
    async (mine: number, onEvent: (event: VadEvent) => void): Promise<boolean> => {
      if (mine !== turn.current) return false;
      if (detector.current) await close();
      let recording = false;
      try {
        const perm = await getRecordingPermissionsAsync();
        if (!perm.granted) return false;
        if (mine !== turn.current) return false;
        await recorder.prepareToRecordAsync(recordingOptions);
        if (mine === turn.current) {
          recorder.record();
          recording = true;
        }
      } catch {
        // 아래에서 놓아 준다.
      }
      if (!recording) {
        // 준비만 된 녹음기를 그대로 두면 안드로이드는 다음 준비가 모두 실패한다.
        try {
          await recorder.stop();
        } catch {
          // 준비되지 않은 녹음기다.
        }
        return false;
      }
      detector.current = createSilenceDetector(currentVad(), Date.now());
      timer.current = setInterval(() => {
        if (!detector.current) return;
        const rms = meteringToRms(readStatus(recorder)?.metering);
        const event = detector.current.feed(rms, Date.now());
        if (event !== 'none') onEvent(event);
      }, TICK_MS);
      return true;
    },
    [recorder, close],
  );

  const start = useCallback(
    (onEvent: (event: VadEvent) => void): Promise<boolean> => {
      const mine = ++turn.current;
      const opened = busy.current.then(() => open(mine, onEvent));
      busy.current = opened;
      return opened;
    },
    [open],
  );

  useEffect(
    () => () => {
      void stop();
    },
    [stop],
  );

  return { start, stop };
}

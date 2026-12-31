import { createAudioPlayer, type AudioPlayer } from 'expo-audio';
import { useFocusEffect } from 'expo-router';
import { useCallback, useRef, useState } from 'react';

import { disposeAudioPlayer } from '@/lib/audio-dispose';
import { isPlaybackExpired } from '@/lib/reading/session-cards';
import { fetchSession } from '@/lib/reading/store';
import type { SessionDetail, SessionRecording } from '@/lib/reading/types';

/** 구간만 들을 때 재생 위치를 보는 간격. */
const RANGE_TICK_MS = 50;

export type PlayOptions = {
  /** 이 구간만 튼다. 시계가 아니라 재생 위치로 멈춘다 — 소리를 불러오는 시간이 구간 길이에서 빠지지 않는다. */
  range?: { fromMs: number; toMs: number };
  /** 끝까지 틀었을 때. 없으면 멈춘다. */
  onDone?: () => void;
};

/** 만료된 재생 주소는 남은 답에도 그대로라 회차를 새로 받는다. 못 받으면 화면에 있던 목록은 둔다. */
export async function refreshRecordings(id: string | undefined, received: (session: SessionDetail) => void) {
  if (!id) return [];
  const detail = await fetchSession(id);
  if (detail) received(detail);
  return detail?.recordings ?? [];
}

/**
 * 회차에 올라간 내 녹음 하나를 튼다 — 회차 상세, 다르게 말한 대사, 발음 보고서가 함께 쓴다.
 * 재생 주소는 10분 서명이라 만료됐으면 refresh 로 회차를 다시 조회해 새 주소를 받는다. 주소를 못 받았거나 재생하지 못하면
 * onFailed 로 알린다. 화면을 떠나면 멈춘다.
 */
export function useRecordingPlayer({ refresh, onFailed }: { refresh: () => Promise<SessionRecording[]>; onFailed: () => void }) {
  const [playingKey, setPlayingKey] = useState<string | null>(null);
  const player = useRef<AudioPlayer | null>(null);
  /** 틀기·멈춤·화면 떠남마다 오르는 번호. 달라졌으면 늦게 받은 주소로 틀지도, 실패를 알리지도 않는다. */
  const run = useRef(0);

  const silence = useCallback(() => {
    run.current += 1;
    disposeAudioPlayer(player.current);
    player.current = null;
  }, []);

  const stop = useCallback(() => {
    silence();
    setPlayingKey(null);
  }, [silence]);

  useFocusEffect(useCallback(() => stop, [stop]));

  const play = async (key: string, rec: SessionRecording, { range, onDone = stop }: PlayOptions = {}): Promise<void> => {
    silence();
    const mine = run.current;
    setPlayingKey(key);
    const fail = () => {
      stop();
      onFailed();
    };
    const fresh = isPlaybackExpired(rec) ? (await refresh()).find((r) => r.id === rec.id) : rec;
    if (mine !== run.current) return;
    if (!fresh?.playback_url) return fail();
    const current = createAudioPlayer({ uri: fresh.playback_url }, range ? { updateInterval: RANGE_TICK_MS } : undefined);
    player.current = current;
    current.addListener('playbackStatusUpdate', (status) => {
      if (mine !== run.current) return;
      if (status.playbackState === 'failed') fail();
      else if (status.didJustFinish || (range && status.currentTime * 1000 >= range.toMs)) onDone();
    });
    if (range) {
      // iOS 는 허용 오차를 0으로 주지 않으면 가까운 다른 자리로 갈 수 있다.
      await current.seekTo(range.fromMs / 1000, 0, 0);
      if (mine !== run.current) return;
    }
    current.play();
  };

  /** 틀고 있는 것을 다시 누르면 멈춘다. */
  const toggle = (key: string, rec: SessionRecording, options?: PlayOptions): void => {
    if (playingKey === key) stop();
    else void play(key, rec, options);
  };

  return { playingKey, play, toggle, stop };
}

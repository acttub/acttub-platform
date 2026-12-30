import { useVideoPlayer, type VideoPlayer } from 'expo-video';
import { useCallback, useRef, useState } from 'react';

import { videoKey } from '@/lib/challenge/entry-thumbs';
import { fullVideoBuffer, limitVideoBuffer, nextVideoBuffer } from '@/lib/video-memory';

/** 같은 영상인지 견줄 이름. 목록을 새로 받으면 같은 파일의 임시 주소도 서명이 바뀌므로 물음표 뒤를 뗀다. */
const fileOf = (uri: string | null) => uri && videoKey(uri);

type Asked = { file: string | null };

const setup = (p: VideoPlayer) => {
  p.loop = true;
  limitVideoBuffer(p);
};

/**
 * 위아래로 넘겨 보는 화면의 재생기 둘. 하나는 보는 영상을 틀고 하나는 다음 영상의 앞부분만 받아 둔다. 넘기면 둘이 자리를 바꾼다.
 * 셋 이상은 두지 않는다 — 안드로이드에서 재생기가 겹쳐 앱 메모리가 찼다(SOMA-699).
 */
export function useFeedPlayers() {
  const one = useVideoPlayer(null, setup);
  const two = useVideoPlayer(null, setup);
  const [turned, setTurned] = useState(false);
  const player = turned ? two : one;
  const spare = turned ? one : two;
  /** 재생기에 올라간 영상({@link fileOf}). 앞은 one, 뒤는 two 다. 받는 중이면 비어 있어, 그동안 앞 영상을 새 자리에 보이지 않는다. */
  const [held, setHeld] = useState<readonly [string | null, string | null]>([null, null]);
  /** 재생기마다 마지막으로 맡긴 영상. 늦게 끝난 것이 새것을 덮지 않게, 같은 파일을 다시 맡겨도 새 물건으로 둔다. */
  const asked = useRef<[Asked | null, Asked | null]>([null, null]).current;

  const put = useCallback(
    async (into: VideoPlayer, uri: string | null) => {
      const at = into === one ? 0 : 1;
      const mark = (now: string | null) => setHeld((was) => (was[at] === now ? was : at === 0 ? [now, was[1]] : [was[0], now]));
      const file = fileOf(uri);
      const mine = { file };
      asked[at] = mine;
      mark(null);
      try {
        // replaceAsync — replace 는 iOS 에서 영상을 주 스레드로 불러와 넘길 때 화면이 멈출 수 있다(SOMA-713).
        await into.replaceAsync(uri);
      } catch (e) {
        if (asked[at] === mine) asked[at] = null;
        throw e;
      }
      if (asked[at] === mine) mark(file);
    },
    [asked, one],
  );

  /** 보는 재생기에 영상을 올린다. 받아 둔 것이면 다시 받지 않는다. `again` 이면 멈춘 채 받는 중인 것도 버리고 다시 받는다. */
  const load = useCallback(
    async (uri: string, again = false) => {
      fullVideoBuffer(player);
      if (!again && asked[player === one ? 0 : 1]?.file === fileOf(uri) && player.status !== 'error') return;
      await put(player, uri);
    },
    [asked, one, player, put],
  );

  /** 다음 영상의 앞부분을 받아 둔다. */
  const prepare = useCallback(
    (uri: string) => {
      if (asked[spare === one ? 0 : 1]?.file === fileOf(uri)) return;
      nextVideoBuffer(spare);
      void put(spare, uri).catch(() => undefined);
    },
    [asked, one, put, spare],
  );

  /** 넘긴 영상을 받아 두었으면 두 재생기의 자리를 바꾼다. 앞 영상은 그 자리에서 멈춘다. */
  const turnTo = useCallback(
    (uri: string | null) => {
      player.pause();
      if (uri && asked[spare === one ? 0 : 1]?.file === fileOf(uri)) setTurned((now) => !now);
    },
    [asked, one, player, spare],
  );

  /** 위에 다른 화면이 올라왔다. 두 영상을 모두 내려놓아 메모리를 돌려준다. */
  const unload = useCallback(() => {
    for (const each of [one, two]) void put(each, null).catch(() => undefined);
  }, [one, put, two]);

  /** 그 영상이 올라간 재생기. 아직이면 null. */
  const playerOf = (uri: string | null) => {
    const file = fileOf(uri);
    return file ? (held[0] === file ? one : held[1] === file ? two : null) : null;
  };

  return { player, playerOf, load, unload, prepare, turnTo };
}

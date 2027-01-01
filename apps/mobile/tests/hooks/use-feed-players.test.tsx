import { act, renderHook } from '@testing-library/react-native';

import { useFeedPlayers } from '@/hooks/use-feed-players';

type Player = { name: string; uri: string | null; status: string; pauses: number; bufferOptions?: { preferredForwardBufferDuration: number }; replies: { uri: string | null; done: () => void; fail: () => void }[] };
const mockPlayers: Player[] = [];
jest.mock('expo-video', () => ({
  useVideoPlayer: (_: null, setup: (player: unknown) => void) => {
    const { useState } = require('react');
    const [player] = useState(() => {
      const made: Player = { name: 'ab'[mockPlayers.length % 2], uri: null, status: 'readyToPlay', pauses: 0, replies: [] };
      Object.assign(made, {
        pause: () => (made.pauses += 1),
        replaceAsync: (uri: string | null) => new Promise<void>((resolve, reject) => made.replies.push({ uri, done: () => { made.uri = uri; resolve(); }, fail: () => reject(new Error('끊김')) })),
      });
      setup(made);
      mockPlayers.push(made);
      return made;
    });
    return player;
  },
}));

const url = (id: string, sign = 1) => `https://files.example/${id}.mp4?X-Amz-Signature=${sign}`;

async function open() {
  mockPlayers.length = 0;
  const { result } = await renderHook(() => useFeedPlayers());
  const [a, b] = mockPlayers;
  const now = () => result.current;
  const run = (work: () => unknown) => act(async () => void work());
  /** 이 영상을 튼다. 못 받으면 부른 화면이 다시 부를 수 있게 실패가 돌아온다. */
  const failed: string[] = [];
  const load = (id: string, sign?: number) => run(() => now().load(url(id, sign)).catch(() => failed.push(id)));
  /** 이 재생기에 마지막으로 맡긴 영상을 다 받았다. */
  const arrive = (player: Player) => run(() => player.replies.at(-1)?.done());
  const shown = (id: string) => (now().playerOf(url(id)) as unknown as Player | null)?.name ?? null;
  return { a, b, now, run, load, failed, arrive, shown };
}

test('다음 영상을 받아 두었으면 넘길 때 재생기만 바꾸고 다시 받지 않는다', async () => {
  const { a, b, now, run, load, arrive, shown } = await open();
  await load('v1');
  expect(shown('v1')).toBeNull();
  await arrive(a);
  expect(shown('v1')).toBe('a');

  await run(() => now().prepare(url('v2')));
  await arrive(b);
  expect(b.bufferOptions?.preferredForwardBufferDuration).toBe(3);
  await run(() => now().turnTo(url('v2')));
  expect([(now().player as unknown as Player).name, a.pauses]).toEqual(['b', 1]);
  // 목록을 새로 받아 서명이 바뀌어도 같은 파일이다.
  await load('v2', 2);
  expect(b.replies).toHaveLength(1);
  expect(b.bufferOptions?.preferredForwardBufferDuration).not.toBe(3);
  expect([shown('v1'), shown('v2')]).toEqual(['a', 'b']);
});

test('받아 두지 않은 영상으로 넘기면 보던 재생기에 새로 받고, 받는 동안 앞 영상을 보이지 않는다', async () => {
  const { a, now, run, load, arrive, shown } = await open();
  await load('v1');
  await arrive(a);
  await run(() => now().turnTo(url('v5')));
  await load('v5');
  expect([(now().player as unknown as Player).name, shown('v1'), shown('v5')]).toEqual(['a', null, null]);
  await arrive(a);
  expect(shown('v5')).toBe('a');
});

test('늦게 끝난 앞 영상이 새 영상 자리를 덮지 않고, 실패한 영상은 다시 받는다', async () => {
  const { a, run, load, failed, arrive, shown } = await open();
  await load('v1');
  await load('v2');
  await run(() => a.replies[0].done());
  expect([shown('v1'), shown('v2')]).toEqual([null, null]);
  await run(() => a.replies[1].fail());
  expect(failed).toEqual(['v2']);
  await load('v2');
  await arrive(a);
  expect([a.replies.length, shown('v2')]).toEqual([3, 'a']);
});

test('다른 화면이 올라오면 두 영상을 모두 내려놓는다', async () => {
  const { a, b, now, run, load, arrive, shown } = await open();
  await load('v1');
  await run(() => now().prepare(url('v2')));
  await arrive(a);
  await arrive(b);
  await run(() => now().unload());
  expect([a.replies.at(-1)?.uri, b.replies.at(-1)?.uri, shown('v1'), shown('v2')]).toEqual([null, null, null, null]);
});

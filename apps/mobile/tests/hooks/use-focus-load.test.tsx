import { act, renderHook } from '@testing-library/react-native';
import { NavigationContext } from 'expo-router/react-navigation';
import type { ReactNode } from 'react';

import { useFocusLoad, useKeptChange } from '@/hooks/use-focus-load';
import { keptRead, resetKeptReads } from '@/lib/kept-reads';

/** useFocusEffect 로 붙은 화면. 떠나고 돌아오게 한다. */
const mockRoute: { enter?: () => void; leave?: () => void } = {};
jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useFocusEffect: (effect: () => void | (() => void)) =>
      useEffect(() => {
        mockRoute.enter = () => {
          mockRoute.leave = effect() ?? undefined;
        };
        mockRoute.enter();
        return () => mockRoute.leave?.();
      }, [effect]),
  };
});

/** 같은 자리의 답이 바뀌었다고 알린다. */
let said = 0;
const change = () =>
  act(async () => {
    const ask = async () => (said += 1);
    for (let i = 0; i < 2; i += 1) {
      await keptRead('screen', 'k', '/v2/community/posts/p1', ask, String);
      jest.setSystemTime(Date.now() + 2_000);
    }
    await jest.advanceTimersByTimeAsync(16);
  });

/** 화면을 띄운다. 라우터의 화면이 아닌 자리(시트)면 focused 를 주지 않는다. */
async function open(focused?: boolean) {
  const screen = { focused, back: null as (() => void) | null };
  const navigation = { isFocused: () => screen.focused, addListener: (_: 'focus', fn: () => void) => { screen.back = fn; return () => { screen.back = null; }; } };
  const wrapper = ({ children }: { children: ReactNode }) =>
    focused === undefined ? children : <NavigationContext.Provider value={navigation as never}>{children}</NavigationContext.Provider>;
  const load = jest.fn();
  const view = await renderHook(() => useKeptChange(load), { wrapper });
  return { screen, load, unmount: view.unmount };
}

beforeEach(() => {
  jest.useFakeTimers();
  resetKeptReads();
});
afterEach(() => jest.useRealTimers());

test('남은 답으로 그린 화면은 새 답이 달라지면 한 번 더 받는다', async () => {
  for (const focused of [true, undefined]) {
    const { load, unmount } = await open(focused);
    await change();
    expect(load).toHaveBeenCalledTimes(1);
    await unmount();
    await change();
    expect(load).toHaveBeenCalledTimes(1);
  }
});

test('다른 화면에 가려진 동안 달라졌으면 돌아왔을 때 한 번 받는다', async () => {
  const { screen, load } = await open(false);
  await change();
  await change();
  expect(load).not.toHaveBeenCalled();
  await act(async () => screen.back?.());
  await act(async () => screen.back?.());
  expect(load).toHaveBeenCalledTimes(1);
});

test('다 받은 화면은 돌아와도 다시 받지 않지만, 떠나 있는 동안이나 돌아온 뒤에 남은 답이 달라지면 받는다', async () => {
  const load = jest.fn(async () => true);
  await renderHook(() => useFocusLoad(load, []));
  const leave = () => act(async () => mockRoute.leave?.());
  const enter = () => act(async () => mockRoute.enter?.());
  await leave();
  await enter();
  expect(load).toHaveBeenCalledTimes(1);
  await change();
  expect(load).toHaveBeenCalledTimes(2);

  await leave();
  await change();
  expect(load).toHaveBeenCalledTimes(2);
  await enter();
  expect(load).toHaveBeenCalledTimes(3);
});

test('같은 조건이면 다시 그려도 요청을 이어가고 조건이 바뀌면 앞 요청을 버린다', async () => {
  const requests: { id: string; alive: () => boolean }[] = [];
  const view = await renderHook((id: string) => useFocusLoad((alive) => {
    requests.push({ id, alive });
  }, [id]), { initialProps: 'a' });

  await view.rerender('a');
  expect(requests).toHaveLength(1);
  expect(requests[0].alive()).toBe(true);
  await view.rerender('b');
  expect(requests.map(({ id }) => id)).toEqual(['a', 'b']);
  expect(requests[0].alive()).toBe(false);
  expect(requests[1].alive()).toBe(true);
  await view.unmount();
  expect(requests[1].alive()).toBe(false);
});

import { act, fireEvent, screen } from '@testing-library/react-native';
import { type Href, router, Stack } from 'expo-router';
import { renderRouter } from 'expo-router/testing-library';
import React from 'react';
import { Pressable, Text } from 'react-native';

import { useDiscardGuard } from '@/hooks/use-discard-guard';

const ask = jest.fn<Promise<boolean>, []>();
let dirty = true;

function Writing() {
  const release = useDiscardGuard(dirty, ask);
  return (
    <Pressable
      onPress={() => {
        release();
        router.replace('/post' as Href);
      }}>
      <Text>올리기</Text>
    </Pressable>
  );
}

const routes = {
  _layout: () => <Stack />,
  index: () => <Text>목록</Text>,
  post: () => <Text>올린 글</Text>,
  write: Writing,
};

async function open() {
  const view = await renderRouter(routes, { initialUrl: '/' });
  await act(async () => router.push('/write' as Href));
  expect(view.getPathname()).toBe('/write');
  return view;
}
const back = () => act(async () => router.back());

beforeEach(() => {
  ask.mockReset();
  dirty = true;
});

test('남기로 하면 화면에 남고, 버리기로 하면 한 번 묻고 나간다', async () => {
  const view = await open();
  ask.mockResolvedValueOnce(false);
  await back();
  expect(view.getPathname()).toBe('/write');

  ask.mockResolvedValueOnce(true);
  await back();
  expect(view.getPathname()).toBe('/');
  expect(ask).toHaveBeenCalledTimes(2);
});

test('쓰던 내용이 없으면 묻지 않고 나간다', async () => {
  dirty = false;
  const view = await open();
  await back();
  expect(view.getPathname()).toBe('/');
  expect(ask).not.toHaveBeenCalled();
});

test('저장을 마치고 스스로 나갈 때는 묻지 않는다', async () => {
  const view = await open();
  await fireEvent.press(screen.getByText('올리기'));
  await act(async () => undefined);
  expect(view.getPathname()).toBe('/post');
  expect(ask).not.toHaveBeenCalled();
});

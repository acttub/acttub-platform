import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import ReadingRoleEdit from '@/app/reading/role-edit';
import { ApiError } from '@/lib/api-request';
import { getCurrent, resetReadingState } from '@/lib/reading/store';

import { openFixtureScript, scriptDetail, TWO_ROLE_LINES } from './fixtures';

let mockParams: Record<string, string> = {};
const mockRouter = { replace: jest.fn(), push: jest.fn(), back: jest.fn(), dismissTo: jest.fn() };
jest.mock('expo-router', () => ({ useRouter: () => mockRouter, useLocalSearchParams: () => mockParams }));
jest.mock('@react-native-async-storage/async-storage', () => {
  const storage = require('@react-native-async-storage/async-storage/jest/async-storage-mock');
  return { __esModule: true, default: storage };
});
// 줄 고치기 페이지 자체는 line-edit-sheet 테스트가 본다. 여기서는 연 줄과 「저장하면 서연으로 옮긴다」만 흉내 낸다.
jest.mock('@/components/line-edit-sheet', () => {
  const React = require('react');
  const { Pressable, Text } = require('react-native');
  const { editScriptLine } = require('@/lib/reading/store');
  return {
    LineEditSheet: ({ scriptId, lineId, original, onClose }: { scriptId: string; lineId: string | null; original: { text: string; characterId: string | null } | null; onClose: (saved: boolean) => void }) =>
      lineId && original
        ? React.createElement(
            Pressable,
            {
              onPress: async () => {
                await editScriptLine(scriptId, lineId, { characterId: 'c2' });
                onClose(true);
              },
            },
            React.createElement(Text, null, `줄 고치기 ${lineId} ${original.characterId} ${original.text}`),
          )
        : null,
  };
});

beforeEach(() => {
  jest.clearAllMocks();
  mockParams = { id: 'c1' };
});

async function show(detail = scriptDetail(TWO_ROLE_LINES)) {
  const { server } = await openFixtureScript(detail);
  await render(<ReadingRoleEdit />);
  return server;
}

test('현재 대본이 없으면 내 대본으로 돌아가는 길을 보여 준다', async () => {
  resetReadingState();
  await render(<ReadingRoleEdit />);
  expect(screen.getByText('대본이 없어요')).toBeOnTheScreen();
});

test('배역 이름·대사 수와 그 배역 대사만 보인다', async () => {
  await show();

  expect(screen.getAllByText('민재').length).toBeGreaterThan(0);
  expect(screen.getByText('대사 2개')).toBeOnTheScreen();
  expect(screen.getByText('오늘 왔구나.')).toBeOnTheScreen();
  expect(screen.getByText('괜찮아.')).toBeOnTheScreen();
  expect(screen.queryByText('응, 늦어서 미안해.')).not.toBeOnTheScreen();
});

test('대사를 눌러 다른 배역으로 옮기면 목록에서 빠지고 대사 수가 줄어든다', async () => {
  const server = await show();
  server.patchLine.mockResolvedValueOnce(
    scriptDetail([...TWO_ROLE_LINES.slice(0, 4), ['dialogue', '서연', '괜찮아.']]),
  );

  await fireEvent.press(screen.getByText('괜찮아.'));
  await fireEvent.press(screen.getByText('줄 고치기 l5 c1 괜찮아.'));

  await waitFor(() => expect(screen.queryByText('괜찮아.')).not.toBeOnTheScreen());
  expect(server.patchLine).toHaveBeenCalledWith('s1', 'l5', { character_id: 'c2' });
  expect(screen.getByText('대사 1개')).toBeOnTheScreen();
});

test('대사가 없는 배역이면 없다고 알린다', async () => {
  mockParams = { id: 'c9' };
  await show();
  expect(screen.getByText('이 배역 대사가 없어요')).toBeOnTheScreen();
});

test('이름을 바꿔 저장하면 서버에 보내고 현재 대본의 이름도 바뀐다', async () => {
  const server = await show();
  const renamed = scriptDetail(TWO_ROLE_LINES);
  renamed.characters[0] = { ...renamed.characters[0], name: '민준' };
  let answer: () => void = () => undefined;
  server.patch.mockImplementationOnce(() => new Promise((resolve) => (answer = () => resolve(renamed))));

  await fireEvent.press(screen.getByText('이름 수정'));
  await fireEvent.changeText(screen.getByLabelText('이름 수정'), ' 민준 ');
  const saving = fireEvent.press(screen.getByText('저장'));
  expect(await screen.findByText('저장 중…')).toBeOnTheScreen();
  await act(async () => answer());
  await saving;

  await waitFor(() => expect(screen.queryByText('저장 중…')).not.toBeOnTheScreen());
  expect(server.patch).toHaveBeenCalledWith('s1', { characters: [{ id: 'c1', name: '민준' }] });
  expect(getCurrent()?.characters[0].name).toBe('민준');
  expect(screen.getAllByText('민준').length).toBeGreaterThan(0);
  expect(screen.queryByText('저장')).not.toBeOnTheScreen();
});

test('겹치는 이름으로 거절되면 입력칸 아래에 알리고, 그 밖의 실패는 저장 실패 문구다', async () => {
  const server = await show();
  server.patch.mockRejectedValueOnce(new ApiError(422, 'bad', 'invalid_characters', 'invalid_characters'));

  await fireEvent.press(screen.getByText('이름 수정'));
  await fireEvent.changeText(screen.getByLabelText('이름 수정'), '서연');
  await fireEvent.press(screen.getByText('저장'));
  expect(await screen.findByText('이미 있는 이름이거나 비어 있어요')).toBeOnTheScreen();

  server.patch.mockRejectedValueOnce(new Error('offline'));
  await fireEvent.press(screen.getByText('저장'));
  expect(await screen.findByText('저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.')).toBeOnTheScreen();
});

test('빈 이름은 보내지 않고 알리며, 취소하면 입력칸을 닫는다', async () => {
  const server = await show();

  await fireEvent.press(screen.getByText('이름 수정'));
  await fireEvent.changeText(screen.getByLabelText('이름 수정'), '  ');
  await fireEvent.press(screen.getByText('저장'));
  expect(screen.getByText('이미 있는 이름이거나 비어 있어요')).toBeOnTheScreen();
  expect(server.patch).not.toHaveBeenCalled();

  await fireEvent.press(screen.getByText('취소'));
  expect(screen.queryByText('이미 있는 이름이거나 비어 있어요')).not.toBeOnTheScreen();
  expect(screen.getByText('이름 수정')).toBeOnTheScreen();
});

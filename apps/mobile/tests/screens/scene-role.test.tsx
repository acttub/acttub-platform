import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import SceneRoleScreen from '@/app/scene-role';
import { takeRecordScript } from '@/lib/practice/record-script';

const mockRouter = { push: jest.fn(), replace: jest.fn(), back: jest.fn() };
let mockParams: Record<string, string> = {};
jest.mock('expo-router', () => ({ useRouter: () => mockRouter, useLocalSearchParams: () => mockParams, Stack: { Screen: () => null } }));
const mockGetScriptDetail = jest.fn();
const mockRememberMyRoles = jest.fn().mockResolvedValue(undefined);
jest.mock('@/lib/reading/store', () => ({
  getScriptDetail: (id: string) => mockGetScriptDetail(id),
  rememberMyRoles: (id: string, roles: string[]) => mockRememberMyRoles(id, roles),
}));

const character = (id: string, name: string, dialogue_count: number, member_ids: string[] = []) => ({
  id,
  name,
  order: 0,
  voice_preset: null,
  voice: 'M1',
  dialogue_count,
  member_ids,
});

const detail = {
  id: 's9',
  title: '옥상 장면',
  characters: [character('c1', '지훈', 2), character('c2', '수아', 1), character('c3', '해설', 0), character('g1', '지훈·수아', 1, ['c1', 'c2'])],
  lines: [
    { id: 'l1', kind: 'dialogue', character_id: 'c1', text: '왜 여기 있어?' },
    { id: 'l2', kind: 'dialogue', character_id: 'c2', text: '그냥.' },
    { id: 'l3', kind: 'dialogue', character_id: 'c1', text: '같이 내려가자.' },
  ],
  scenes: [],
};

beforeEach(() => {
  jest.clearAllMocks();
  mockParams = { scriptId: 's9', from: 'row' };
});

test('대사 있는 인물만 고르기 카드로 보이고, 하나 이상 골라야 「촬영하기」가 켜진다. 누르면 배역을 기억하고 장면 촬영을 연다', async () => {
  mockGetScriptDetail.mockResolvedValue(detail);
  await render(<SceneRoleScreen />);

  expect(await screen.findByText('누구를 연기할까요?')).toBeOnTheScreen();
  expect(screen.getAllByRole('radio').map((c) => c.props.accessibilityLabel)).toEqual(['지훈', '수아']);
  expect(screen.getByRole('button', { name: '촬영하기' })).toBeDisabled();

  // 여러 명 고를 수 있고, 다시 누르면 뺀다. 이름은 누른 순서가 아니라 대본 순서로 싣는다.
  await fireEvent.press(screen.getByText('수아'));
  await fireEvent.press(screen.getByText('지훈'));
  expect(screen.getByRole('radio', { name: '지훈', selected: true })).toBeOnTheScreen();
  expect(screen.getByRole('radio', { name: '수아', selected: true })).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '촬영하기' }));

  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/record-video', params: { mode: 'scene', from: 'row' } }));
  expect(mockGetScriptDetail).toHaveBeenCalledWith('s9');
  expect(mockRememberMyRoles).toHaveBeenCalledWith('s9', ['지훈', '수아']);
  const script = takeRecordScript();
  expect(script).toMatchObject({ scriptId: 's9', role: '지훈, 수아', title: '옥상 장면' });
  expect(script?.lines.map((l) => l.mine)).toEqual([true, true, true]);
});

test('한 명을 골랐다가 다시 누르면 빠지고 「촬영하기」가 꺼진다', async () => {
  mockGetScriptDetail.mockResolvedValue(detail);
  await render(<SceneRoleScreen />);

  await fireEvent.press(await screen.findByText('지훈'));
  expect(screen.getByRole('button', { name: '촬영하기' })).toBeEnabled();
  await fireEvent.press(screen.getByText('지훈'));
  expect(screen.getByRole('button', { name: '촬영하기' })).toBeDisabled();
});

test('대본을 못 받으면 다시 시도를 보이고, 누르면 다시 받는다', async () => {
  mockGetScriptDetail.mockRejectedValueOnce(new Error('net')).mockResolvedValueOnce(detail);
  await render(<SceneRoleScreen />);

  expect(await screen.findByText('대본을 열지 못했어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
  expect(await screen.findByText('누구를 연기할까요?')).toBeOnTheScreen();
  expect(mockGetScriptDetail).toHaveBeenCalledTimes(2);
});

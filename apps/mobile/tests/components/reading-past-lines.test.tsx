import { fireEvent, render, screen } from '@testing-library/react-native';
import type { PressableProps } from 'react-native';

import { PastLines } from '@/components/reading/line-view';
import { createRun, recordSaid, type RunState } from '@/lib/reading/session-run';
import type { SavedScript } from '@/lib/reading/store';

const RUN = createRun({
  lines: Array.from({ length: 200 }, (_, i) => ({ type: 'dialogue' as const, role: i % 2 ? '서연' : '민재', text: `대사 ${i + 1}` })),
  lineIds: Array.from({ length: 200 }, (_, i) => `l${i + 1}`),
  myRoles: ['민재'],
  startIndex: 0,
  endIndex: 199,
});
const NO_CHARACTERS: SavedScript['characters'] = [];
const onJump = jest.fn();
const past = (run: RunState, over: { masking?: boolean } = {}) => (
  <PastLines run={run} upTo={run.index} characters={NO_CHARACTERS} masking={false} compares onJump={onJump} {...over} />
);

// 말한 것만 바뀌면 컴파일러가 배역 이름은 재사용한다. 묶음마다 하나인 누름 영역을 그린 횟수를 센다.
const native = jest.requireActual('react-native');
const { Pressable } = native;
const drawn = jest.fn((props: PressableProps) => <Pressable {...props} />);
jest.spyOn(native, 'Pressable', 'get').mockReturnValue(drawn);
beforeEach(() => jest.clearAllMocks());

test('줄이 넘어가면 새로 지나간 대사만 그리고, 앞의 대사도 그대로 눌린다', async () => {
  const { rerender } = await render(past({ ...RUN, index: 100 }));
  expect(drawn).toHaveBeenCalledTimes(100);
  drawn.mockClear();

  await rerender(past({ ...RUN, index: 101 }));
  expect(drawn).toHaveBeenCalledTimes(1);
  expect(screen.getAllByText(/^대사 \d+$/)).toHaveLength(101);

  await fireEvent.press(screen.getByText('대사 3'));
  expect(onJump).toHaveBeenCalledWith(2);
});

test('가린 내 대사에 말한 것이 더해지면 그 대사만 다시 그린다', async () => {
  const { rerender } = await render(past({ ...RUN, index: 100 }, { masking: true }));
  expect(screen.queryByText(/^말한 것/)).not.toBeOnTheScreen();
  drawn.mockClear();

  const said = recordSaid({ ...RUN, index: 2 }, '대사 셋').said;
  await rerender(past({ ...RUN, index: 100, said }, { masking: true }));
  expect(screen.getByText('말한 것  대사 셋')).toBeOnTheScreen();
  expect(drawn).toHaveBeenCalledTimes(1);
});

test('가리기를 켜면 지나간 내 대사에 말한 것을 펼치고, 끄면 원문만 보인다', async () => {
  const run = { ...recordSaid(RUN, '대사 하나'), index: 4 };
  const { rerender } = await render(past(run));
  expect(screen.queryByText(/^말한 것/)).not.toBeOnTheScreen();

  await rerender(past(run, { masking: true }));
  expect(screen.getByText('말한 것  대사 하나')).toBeOnTheScreen();

  await rerender(past(run));
  expect(screen.queryByText(/^말한 것/)).not.toBeOnTheScreen();
});

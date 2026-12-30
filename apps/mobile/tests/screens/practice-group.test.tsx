import { act, fireEvent, render, screen, within, waitFor } from '@testing-library/react-native';

import PracticeGroupScreen from '@/app/practice-group';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import { hasSeenSpotlight, markSpotlightSeen } from '@/lib/guide-state';
import { forgetLocalCopy } from '@/lib/library/library-runner';
import { setContinueOrigin } from '@/lib/practice/session-state';
import type { CoachConversation, PracticeGroupDetail, PracticeRound } from '@/lib/practice/types';

const mockRouter = { push: jest.fn(), back: jest.fn(), canGoBack: jest.fn() };
let mockParams: { rootId?: string } = {};
jest.mock('expo-router', () => {
  const { Text, View } = require('react-native');
  return {
    Stack: {
      Screen: ({ options }: { options: { title: string; headerRight: () => unknown } }) => (
        <View testID="header">
          <Text>{options.title}</Text>
          {options.headerRight() as never}
        </View>
      ),
    },
    useRouter: () => mockRouter,
    useLocalSearchParams: () => mockParams,
  };
});
jest.mock('@react-native-async-storage/async-storage', () =>
  require('@react-native-async-storage/async-storage/jest/async-storage-mock'),
);
jest.mock('@/lib/api', () => ({
  api: { getPracticeGroup: jest.fn(), getConversation: jest.fn(), patchPracticeGroup: jest.fn(), getVideo: jest.fn(), purgeVideoFile: jest.fn(), deletePracticeGroup: jest.fn() },
}));
jest.mock('expo-video', () => ({
  useVideoPlayer: () => ({ play: jest.fn(), pause: jest.fn() }),
  VideoView: 'VideoView',
}));
jest.mock('@/lib/library/library-runner', () => ({ forgetLocalCopy: jest.fn(async () => undefined) }));
jest.mock('@/lib/practice/session-state', () => ({ setContinueOrigin: jest.fn() }));
jest.mock('@/lib/guide-state', () => ({ hasSeenSpotlight: jest.fn(), markSpotlightSeen: jest.fn() }));
jest.mock('@/hooks/use-spotlight-target', () => ({ useSpotlightTarget: () => ({ ref: undefined, onLayout: undefined }) }));
jest.mock('@/components/spotlight-guide', () => {
  const { Pressable, Text } = require('react-native');
  return {
    SpotlightGuide: ({ visible, steps, onDone }: { visible: boolean; steps: { text: string }[]; onDone: () => void }) =>
      visible ? (
        <Pressable accessibilityRole="button" onPress={onDone}>
          <Text>{steps.map((s) => s.text).join(',')}</Text>
        </Pressable>
      ) : null,
  };
});

/** 열린 메뉴가 화면에서 완전히 사라졌다는 iOS 의 신호. 닫히면 메뉴가 없어지므로 누르기 전에 잡아 둔다. */
const menuDismissed = () => screen.container.queryAll((node) => typeof node.props.onDismiss === 'function')[0].props.onDismiss as () => void;
const getGroup = api.getPracticeGroup as jest.Mock;
const getConversation = api.getConversation as jest.Mock;
const patchGroup = api.patchPracticeGroup as jest.Mock;

function round(overrides: Partial<PracticeRound>): PracticeRound {
  return {
    id: 'p1',
    ordinal: 1,
    video_id: null,
    created_at: '2026-03-05T03:00:00Z',
    stage: 'closed' as PracticeRound['stage'],
    message_count: 4,
    note: null,
    conversation_id: null,
    previous_conversations: [],
    ...overrides,
  };
}

function group(overrides: Partial<PracticeGroupDetail> = {}): PracticeGroupDetail {
  return {
    root_id: 'root1',
    title: '이별 통보 장면',
    ordinal_count: 2,
    in_progress_practice_id: null,
    favorite: false,
    hidden_at: null,
    video_id: 'v1',
    last_conversation_id: 'conv-last',
    practices: [
      round({ id: 'p1', ordinal: 1, note: { id: 'n1', title: '첫 숨', kind: 'action' }, conversation_id: 'conv-1' }),
      round({
        id: 'p2',
        ordinal: 2,
        message_count: 0,
        created_at: '2026-03-06T03:00:00Z',
        previous_conversations: [{ id: 'conv-old', status: 'closed' as never, created_at: '2026-03-06T01:00:00Z' }],
      }),
    ],
    ...overrides,
  };
}

function conversation(messages: [number, 'coach' | 'actor', string][]): CoachConversation {
  return {
    id: 'c',
    practice_id: null,
    status: 'closed' as never,
    close_reason: null,
    created_at: null,
    revision: 1,
    coach_reply_count: 1,
    reply_limit: 8,
    messages: messages.map(([turn_index, role, text]) => ({ turn_index, role, text, created_at: null })),
  };
}

const header = () => within(screen.getByTestId('header'));

beforeEach(() => {
  jest.clearAllMocks();
  mockParams = { rootId: 'root1' };
  getGroup.mockResolvedValue(group());
  (hasSeenSpotlight as jest.Mock).mockResolvedValue(true);
});

test('묶음 제목·회차 흐름·노트 보기를 보여 준다', async () => {
  await render(<PracticeGroupScreen />);

  expect(await screen.findByText('2회')).toBeOnTheScreen();
  expect(getGroup).toHaveBeenCalledWith('root1');
  expect(screen.getByText('이별 통보 장면')).toBeOnTheScreen();
  expect(screen.getByText('1차 · 대화 4개 · 첫 숨')).toBeOnTheScreen();
  expect(screen.getByText('2차 · 대화 0개 · 아직 정리 없음')).toBeOnTheScreen();
  expect(screen.getByText('3월 5일')).toBeOnTheScreen();
  expect(screen.getByText('이전 대화 · 3월 6일')).toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('button', { name: /노트 보기/ }));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/report-detail', params: { practiceId: 'p1' } });

  expect(screen.queryByRole('button', { name: '연습 영상 보기' })).not.toBeOnTheScreen();
});

test('대화를 누르면 순서대로 펼치고, 못 읽으면 InlineError 의 다시 시도로 다시 받는다', async () => {
  getConversation
    .mockResolvedValueOnce(conversation([[2, 'coach', '어땠어요?'], [1, 'actor', '긴장했어요']]))
    .mockRejectedValueOnce(new Error('down'))
    .mockResolvedValueOnce(conversation([[1, 'coach', '다시 받은 말']]));
  await render(<PracticeGroupScreen />);

  await fireEvent.press(await screen.findByRole('button', { name: '마지막 대화' }));
  expect(getConversation).toHaveBeenCalledWith('conv-last');
  expect(screen.getAllByText(/^(긴장했어요|어땠어요\?)$/).map((n) => n.props.children)).toEqual(['긴장했어요', '어땠어요?']);
  expect(screen.getByLabelText('나')).toBeOnTheScreen();
  expect(screen.getByLabelText('코치')).toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('button', { name: '이전 대화 · 3월 6일' }));
  expect(getConversation).toHaveBeenLastCalledWith('conv-old');
  expect(await screen.findByText('대화를 불러오지 못했어요')).toBeOnTheScreen();
  expect(screen.queryByText('긴장했어요')).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
  expect(getConversation).toHaveBeenLastCalledWith('conv-old');
  expect(await screen.findByText('다시 받은 말')).toBeOnTheScreen();
  expect(screen.queryByText('대화를 불러오지 못했어요')).not.toBeOnTheScreen();
});

test('「마치기」가 보낸 끝 신호는 내가 쓴 말이 아니라 기록에서도 보이지 않는다', async () => {
  getConversation.mockResolvedValue(conversation([[1, 'coach', '오늘은 여기까지 할까요?'], [2, 'actor', '그만'], [3, 'coach', '그만']]));
  await render(<PracticeGroupScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '마지막 대화' }));

  expect(await screen.findByText('오늘은 여기까지 할까요?')).toBeOnTheScreen();
  expect(screen.getAllByText('그만')).toHaveLength(1);
});

test('마지막 대화가 회차 대화와 같아도 누른 줄 아래에 한 번만 펼친다', async () => {
  const groupWithSame = group();
  groupWithSame.practices[0] = { ...groupWithSame.practices[0], conversation_id: 'conv-last' };
  getGroup.mockResolvedValue(groupWithSame);
  getConversation.mockResolvedValue(conversation([[1, 'coach', '한 번만']]));
  await render(<PracticeGroupScreen />);

  await fireEvent.press(await screen.findByRole('button', { name: '마지막 대화' }));
  expect(await screen.findAllByText('한 번만')).toHaveLength(1);

  // 회차의 「대화」를 누르면 그 아래로 옮겨 붙고, 다시 받지 않는다.
  await fireEvent.press(screen.getByRole('button', { name: '대화' }));
  expect(screen.getAllByText('한 번만')).toHaveLength(1);
  expect(getConversation).toHaveBeenCalledTimes(1);
});

test('먼저 누른 대화가 늦게 오면 버린다', async () => {
  let resolveFirst!: (v: CoachConversation) => void;
  let rejectSecond!: (e: unknown) => void;
  getConversation
    .mockReturnValueOnce(new Promise((r) => (resolveFirst = r)))
    .mockReturnValueOnce(new Promise((_, j) => (rejectSecond = j)))
    .mockResolvedValueOnce(conversation([[1, 'coach', '세 번째']]));
  await render(<PracticeGroupScreen />);
  await screen.findByText('2회');

  await fireEvent.press(screen.getByRole('button', { name: '마지막 대화' }));
  await fireEvent.press(screen.getByRole('button', { name: '이전 대화 · 3월 6일' }));
  await fireEvent.press(screen.getByRole('button', { name: '대화' }));
  expect(await screen.findByText('세 번째')).toBeOnTheScreen();

  await act(async () => {
    resolveFirst(conversation([[1, 'coach', '첫 번째']]));
    rejectSecond(new Error('late'));
  });
  expect(screen.queryByText('첫 번째')).not.toBeOnTheScreen();
  expect(screen.queryByText('대화를 불러오지 못했어요')).not.toBeOnTheScreen();
});

test('열린 테이크가 없으면 다음 테이크를 마지막 회차에 이어 만든다', async () => {
  await render(<PracticeGroupScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '다음 테이크 찍기' }));

  expect(setContinueOrigin).toHaveBeenCalledWith({ kind: 'group', rootId: 'root1', practiceId: 'p2' });
  expect(mockRouter.push).toHaveBeenCalledWith('/upload');
});

test('영상이 있으면 「연습 영상 보기」 줄이 보이고, 지워졌으면 안내만 보인다', async () => {
  const { api } = require('@/lib/api');
  api.getVideo.mockResolvedValueOnce({ id: 'v1', playback_url: 'https://cdn/v1.mp4', purged_at: null });
  await render(<PracticeGroupScreen />);
  expect(await screen.findByRole('button', { name: /연습 영상 보기/ })).toBeOnTheScreen();
});

test('영상이 지워졌으면 「영상이 지워졌어요」', async () => {
  const { api } = require('@/lib/api');
  api.getVideo.mockResolvedValueOnce({ id: 'v1', playback_url: null, purged_at: '2026-10-20T00:00:00Z' });
  await render(<PracticeGroupScreen />);
  expect(await screen.findByText('영상이 지워졌어요')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '연습 영상 보기' })).not.toBeOnTheScreen();
});

test('회차가 없으면 묶음 id로 다음 테이크를 만든다', async () => {
  getGroup.mockResolvedValue(group({ practices: [], video_id: null, last_conversation_id: null, title: null, situation: '옥상 장면' }));
  await render(<PracticeGroupScreen />);

  expect(await screen.findByText('옥상 장면')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '연습 영상 보기' })).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '다음 테이크 찍기' }));
  expect(setContinueOrigin).toHaveBeenCalledWith({ kind: 'group', rootId: 'root1', practiceId: 'root1' });
});

test('대화 중인 테이크가 있으면 그 회차 카드에서 대화로 돌아간다', async () => {
  getGroup.mockResolvedValue(group({ in_progress_practice_id: 'p2' }));
  await render(<PracticeGroupScreen />);

  await fireEvent.press(await screen.findByRole('button', { name: '대화 이어 가기' }));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/coach', params: { practiceId: 'p2' } });
  expect(screen.queryByRole('button', { name: '다음 테이크 찍기' })).not.toBeOnTheScreen();
  expect(hasSeenSpotlight).not.toHaveBeenCalled();
});

const purgeVideoFile = api.purgeVideoFile as jest.Mock;
const getVideo = api.getVideo as jest.Mock;

async function openMenu() {
  await screen.findByText('2회');
  await fireEvent.press(header().getByRole('button', { name: '연습 메뉴' }));
}

describe('머리 ⋯ 메뉴', () => {
  test('제목 바꾸기·기록에서 숨기기·피드백 요청·영상 지우기를 이 순서로 보인다', async () => {
    getVideo.mockResolvedValue({ id: 'v1', playback_url: 'https://cdn/v1.mp4', purged_at: null });
    await render(<PracticeGroupScreen />);
    await openMenu();

    expect(screen.getByText('이 연습')).toBeOnTheScreen();
    const items = within(screen.getByTestId('anchored-menu')).getAllByRole('button').map((b) => b.props.accessibilityLabel);
    expect(items).toEqual(['제목 바꾸기', '기록에서 숨기기', '피드백 요청', '영상 지우기', '삭제']);
    expect(header().getAllByRole('button')).toHaveLength(1);
  });

  test('피드백 요청은 이 묶음의 영상 하나만 들고 요청 화면으로 간다', async () => {
    getVideo.mockResolvedValue({ id: 'v1', playback_url: 'https://cdn/v1.mp4', purged_at: null });
    await render(<PracticeGroupScreen />);
    await openMenu();

    await fireEvent.press(screen.getByText('피드백 요청'));

    expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/feedback-request', params: { videoId: expect.any(String) } });
  });

  test('영상이 없거나 이미 지웠으면 영상 지우기를 두지 않는다', async () => {
    getVideo.mockResolvedValue({ id: 'v1', playback_url: null, purged_at: '2026-10-20T00:00:00Z' });
    await render(<PracticeGroupScreen />);
    await screen.findByText('영상이 지워졌어요');
    await openMenu();

    expect(screen.queryByText('영상 지우기')).not.toBeOnTheScreen();
    expect(screen.queryByText('피드백 요청')).not.toBeOnTheScreen();
  });

  test('제목 바꾸기는 묶음 제목을 보낸다', async () => {
    patchGroup.mockResolvedValue(group({ title: '새 제목' }));
    await render(<PracticeGroupScreen />);
    await openMenu();
    const dismissed = menuDismissed();
    await fireEvent.press(screen.getByText('제목 바꾸기'));
    // iOS 는 닫히는 메뉴 위에 새 창을 띄우지 못한다.
    expect(screen.queryByDisplayValue('이별 통보 장면')).not.toBeOnTheScreen();
    await act(async () => dismissed());

    const input = await screen.findByDisplayValue('이별 통보 장면');
    await fireEvent.changeText(input, ' 새 제목 ');
    await fireEvent.press(screen.getByRole('button', { name: '저장' }));

    expect(patchGroup).toHaveBeenCalledWith('root1', { title: '새 제목' });
    expect(await screen.findByText('새 제목')).toBeOnTheScreen();
  });

  test('제목을 못 바꾸면 칸 아래에 실패 줄을 보인다', async () => {
    patchGroup.mockRejectedValue(new Error('down'));
    await render(<PracticeGroupScreen />);
    await openMenu();
    const dismissed = menuDismissed();
    await fireEvent.press(screen.getByText('제목 바꾸기'));
    await act(async () => dismissed());
    await fireEvent.press(await screen.findByRole('button', { name: '저장' }));

    expect(await screen.findByText('제목을 바꾸지 못했어요. 다시 눌러 주세요.')).toBeOnTheScreen();
    expect(screen.queryByText('비우면 노트 첫 줄을 제목으로 써요')).not.toBeOnTheScreen();
  });

  test('영상 지우기는 확인 뒤 영상 파일만 지우고 결과를 알린다', async () => {
    getVideo.mockResolvedValue({ id: 'v1', playback_url: 'https://cdn/v1.mp4', purged_at: null });
    purgeVideoFile.mockResolvedValue(undefined);
    await render(<PracticeGroupScreen />);
    await screen.findByRole('button', { name: /연습 영상 보기/ });
    await openMenu();
    await fireEvent.press(screen.getByText('영상 지우기'));

    expect(await screen.findByText('영상을 지울까요?')).toBeOnTheScreen();
    expect(screen.getByText('노트와 대화는 남아요. 영상은 다시 볼 수 없어요.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '지우기' }));

    expect(purgeVideoFile).toHaveBeenCalledWith('v1');
    expect(await screen.findByText('영상을 지웠어요')).toBeOnTheScreen();
    expect(patchGroup).not.toHaveBeenCalled();
  });
});

test('챌린지에 공개한 영상은 지우지 못하는 까닭을 알린다', async () => {
  getVideo.mockResolvedValue({ id: 'v1', playback_url: 'https://cdn/v1.mp4', purged_at: null });
  purgeVideoFile.mockRejectedValue(new ApiError(409, 'video_in_public_entry', 'video_in_public_entry', 'video_in_public_entry'));
  await render(<PracticeGroupScreen />);
  await screen.findByRole('button', { name: /연습 영상 보기/ });
  await openMenu();
  await fireEvent.press(screen.getByText('영상 지우기'));
  await fireEvent.press(await screen.findByRole('button', { name: '지우기' }));

  expect(await screen.findByText('영상을 지우지 못했어요')).toBeOnTheScreen();
  expect(screen.getByText('챌린지에 공개한 영상이에요. 챌린지 기록에서 비공개로 바꾸거나 지운 뒤에 지울 수 있어요.')).toBeOnTheScreen();
});

describe('삭제', () => {
  const deleteGroup = api.deletePracticeGroup as jest.Mock;

  test('확인하면 지우고 이전 화면으로 돌아간다', async () => {
    mockRouter.canGoBack.mockReturnValue(true);
    deleteGroup.mockResolvedValue(undefined);
    await render(<PracticeGroupScreen />);
    await openMenu();
    await fireEvent.press(screen.getByText('삭제'));
    expect(await screen.findByText('이 연습을 삭제할까요?')).toBeOnTheScreen();
    expect(screen.getByText('영상, 노트, 코치 대화가 모두 지워지고 되돌릴 수 없어요.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '삭제' }));

    await waitFor(() => expect(mockRouter.back).toHaveBeenCalledTimes(1));
    expect(deleteGroup).toHaveBeenCalledWith('root1');
  });

  test('지우면 그 연습의 영상 사본을 폰에서도 지우고, 못 지웠으면 그대로 둔다', async () => {
    getGroup.mockResolvedValue(group({ practices: [round({ id: 'p1', video_id: 'v1' }), round({ id: 'p2', ordinal: 2 }), round({ id: 'p3', ordinal: 3, video_id: 'v3' })] }));
    const remove = async () => {
      await render(<PracticeGroupScreen />);
      await openMenu();
      await fireEvent.press(screen.getByText('삭제'));
      await fireEvent.press(await screen.findByRole('button', { name: '삭제' }));
    };
    deleteGroup.mockRejectedValue(new Error('서버 오류'));
    await remove();
    expect(await screen.findByText('삭제하지 못했어요')).toBeOnTheScreen();
    expect(forgetLocalCopy).not.toHaveBeenCalled();
    await screen.unmount();

    deleteGroup.mockResolvedValue(undefined);
    await remove();
    await waitFor(() => expect((forgetLocalCopy as jest.Mock).mock.calls).toEqual([['v1'], ['v3']]));
  });

  test('취소하면 지우지 않는다', async () => {
    await render(<PracticeGroupScreen />);
    await openMenu();
    await fireEvent.press(screen.getByText('삭제'));
    await fireEvent.press(await screen.findByRole('button', { name: '취소' }));

    expect(deleteGroup).not.toHaveBeenCalled();
    expect(mockRouter.back).not.toHaveBeenCalled();
  });

  test('실패하면 까닭을 알리고 화면에 남는다', async () => {
    deleteGroup.mockRejectedValue(new Error('서버 오류'));
    await render(<PracticeGroupScreen />);
    await openMenu();
    await fireEvent.press(screen.getByText('삭제'));
    await fireEvent.press(await screen.findByRole('button', { name: '삭제' }));

    expect(await screen.findByText('삭제하지 못했어요')).toBeOnTheScreen();
    expect(mockRouter.back).not.toHaveBeenCalled();
  });
});

describe('기록에서 숨기기', () => {
  async function hide() {
    await openMenu();
    await fireEvent.press(screen.getByText('기록에서 숨기기'));
    expect(await screen.findByText('이 연습을 기록에서 숨길까요?')).toBeOnTheScreen();
    expect(screen.getByText('목록에서 빠져요. 나중에 다시 보이게 할 수 있어요.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '숨기기' }));
  }

  test('확인하면 숨기고 돌아갈 목록이 있으면 그 목록으로 간다', async () => {
    mockRouter.canGoBack.mockReturnValue(true);
    patchGroup.mockResolvedValue(group({ hidden_at: '2026-10-20T00:00:00Z' }));
    await render(<PracticeGroupScreen />);
    await hide();

    expect(patchGroup).toHaveBeenCalledWith('root1', { hidden: true });
    expect(mockRouter.back).toHaveBeenCalledTimes(1);
  });

  test('돌아갈 곳이 없으면 머리 버튼을 지우고 아래에 다시 보이기를 둔다', async () => {
    mockRouter.canGoBack.mockReturnValue(false);
    patchGroup.mockResolvedValue(group({ hidden_at: '2026-10-20T00:00:00Z' }));
    await render(<PracticeGroupScreen />);
    await hide();

    expect(await screen.findByRole('button', { name: '다시 보이기' })).toBeOnTheScreen();
    expect(header().queryByRole('button')).not.toBeOnTheScreen();
    expect(screen.getByRole('button', { name: '다음 테이크 찍기' })).toBeOnTheScreen();
  });

  test('다시 보이기는 묻지 않고 되돌린다', async () => {
    getGroup.mockResolvedValue(group({ hidden_at: '2026-10-20T00:00:00Z' }));
    patchGroup.mockResolvedValue(group());
    await render(<PracticeGroupScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: '다시 보이기' }));
    expect(patchGroup).toHaveBeenCalledWith('root1', { hidden: false });
    expect(await header().findByRole('button', { name: '연습 메뉴' })).toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: '다시 보이기' })).not.toBeOnTheScreen();
  });

  test('취소하면 보내지 않는다', async () => {
    await render(<PracticeGroupScreen />);
    await openMenu();
    await fireEvent.press(screen.getByText('기록에서 숨기기'));
    await fireEvent.press(await screen.findByRole('button', { name: '취소' }));
    expect(patchGroup).not.toHaveBeenCalled();
  });

  test.each([
    [new Error('권한 없음'), '권한 없음'],
    ['boom', '잠시 후 다시 시도해 주세요.'],
  ])('실패하면 결과 문장 제목으로 알린다 (%#)', async (cause, message) => {
    patchGroup.mockRejectedValue(cause);
    await render(<PracticeGroupScreen />);
    await hide();

    expect(await screen.findByText('숨기지 못했어요')).toBeOnTheScreen();
    expect(screen.getByText(message)).toBeOnTheScreen();
  });
});

test('못 불러오면 오류 화면을 보이고 다시 시도로 다시 읽는다', async () => {
  getGroup.mockRejectedValueOnce(new Error('down'));
  await render(<PracticeGroupScreen />);

  expect(await screen.findByText('연습 기록을 불러오지 못했어요')).toBeOnTheScreen();
  expect(header().getByText('연습 기록')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
  expect(await screen.findByText('2회')).toBeOnTheScreen();
  expect(getGroup).toHaveBeenCalledTimes(2);
});

test('처음 받다 실패한 뒤 다시 시도할 때는 첫 화면의 뼈대를 다시 그리지 않는다', async () => {
  let finish!: () => void;
  getGroup.mockRejectedValueOnce(new Error('down')).mockReturnValueOnce(new Promise((resolve) => {
    finish = () => resolve(group());
  }));
  await render(<PracticeGroupScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '다시 시도' }));
  expect(screen.queryByTestId('skeleton')).not.toBeOnTheScreen();
  await act(async () => finish());
  expect(screen.getByText('2회')).toBeOnTheScreen();
});

test('묶음 id 없이 열면 읽지 않고 뼈대 대신 오류 화면을 보인다', async () => {
  mockParams = {};
  await render(<PracticeGroupScreen />);
  expect(await screen.findByText('연습 기록을 불러오지 못했어요')).toBeOnTheScreen();
  expect(getGroup).not.toHaveBeenCalled();
  expect(screen.queryByRole('button', { name: '다시 시도' })).not.toBeOnTheScreen();
});

describe('처음 한 번 비추는 안내', () => {
  test('본 적이 없으면 잠시 뒤 다음 테이크 버튼을 비추고, 닫으면 본 것으로 남긴다', async () => {
    jest.useFakeTimers();
    try {
      (hasSeenSpotlight as jest.Mock).mockResolvedValue(false);
      await render(<PracticeGroupScreen />);
      await screen.findByText('2회');
      expect(hasSeenSpotlight).toHaveBeenCalledWith('group');
      expect(screen.queryByText('guide.spotContinue')).not.toBeOnTheScreen();

      await act(() => jest.advanceTimersByTime(300));
      await fireEvent.press(screen.getByText('guide.spotContinue'));

      expect(markSpotlightSeen).toHaveBeenCalledWith('group');
      expect(screen.queryByText('guide.spotContinue')).not.toBeOnTheScreen();
    } finally {
      jest.useRealTimers();
    }
  });
});

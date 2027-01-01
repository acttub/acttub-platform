import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import SavedVideosScreen from '@/app/saved-videos';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import { dropTouched, keptMode, keptRead } from '@/lib/kept-reads';
import { resetLastReads } from '@/lib/last-reads';
import { screenApi } from '@/lib/screen-api';
import { entryCard } from '../helpers/challenge-card';

const mockRouter = { back: jest.fn(), push: jest.fn() };
let mockParams: { tab?: string } = {};
jest.mock('expo-router', () => ({
  Stack: { Screen: () => null },
  useRouter: () => mockRouter,
  useLocalSearchParams: () => mockParams,
}));
jest.mock('@/lib/api', () => ({
  api: { listSavedEntries: jest.fn(), listMyChallengeEntries: jest.fn(), saveEntry: jest.fn() },
}));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));

const listSaved = api.listSavedEntries as jest.Mock;
const listMine = api.listMyChallengeEntries as jest.Mock;
const saveEntry = api.saveEntry as jest.Mock;

const savedA = entryCard({ id: 's1', author: { name: '태오', user_id: 'u2', photo_url: null }, caption: '눈빛 참고', like_count: 12 });
const savedB = entryCard({ id: 's2', author: { name: '민재', user_id: 'u3', photo_url: null }, caption: null, like_count: 3 });
const mineA = entryCard({ id: 'm1', author: { name: '나', user_id: 'me', photo_url: null }, caption: '첫 도전', is_mine: true });

beforeEach(() => {
  resetLastReads();
  jest.clearAllMocks();
  mockParams = {};
  listSaved.mockResolvedValue({ entries: [savedA, savedB], my_entry_count: 1, saved_count: 2, next_cursor: null });
  listMine.mockResolvedValue({ entries: [mineA], next_cursor: null });
});

test('기본은 저장한 영상 탭이고 두 탭의 개수를 보여 준다', async () => {
  await render(<SavedVideosScreen />);

  expect(await screen.findByText('눈빛 참고')).toBeOnTheScreen();
  expect(screen.getByRole('tab', { name: '저장한 영상 2' })).toBeSelected();
  expect(screen.getByRole('tab', { name: '내 영상 1' })).not.toBeSelected();
  expect(screen.getByText('다른 사람 연기에서 참고할 부분을 모아 뒀어요.')).toBeOnTheScreen();
  expect(screen.getByText('12 · 태오')).toBeOnTheScreen();
  expect(screen.queryByText('첫 도전')).not.toBeOnTheScreen();
});

test('내 영상 탭으로 열면 내 참여작만 보이고 저장 풀기 버튼이 없다', async () => {
  mockParams = { tab: 'mine' };
  await render(<SavedVideosScreen />);

  expect(await screen.findByText('첫 도전')).toBeOnTheScreen();
  expect(screen.getByText('챌린지에 올린 내 연기 영상이에요.')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '저장' })).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('tab', { name: '저장한 영상 2' }));
  expect(screen.getAllByRole('button', { name: '저장' })).toHaveLength(2);
});

test('영상을 누르면 어느 탭에서 열었는지 남기고 재생 화면으로 간다', async () => {
  await render(<SavedVideosScreen />);
  await fireEvent.press(await screen.findByText('눈빛 참고'));

  expect(logEvent).toHaveBeenCalledWith('saved_video_open', { id: 's1', tab: 'saved' });
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/challenge-play', params: { entryId: 's1' } });
});

test('저장을 풀면 바로 목록에서 빠지고 서버에 풀기를 보낸다', async () => {
  saveEntry.mockResolvedValue(undefined);
  await render(<SavedVideosScreen />);
  await screen.findByText('눈빛 참고');

  await fireEvent.press(screen.getAllByRole('button', { name: '저장' })[0]);

  expect(saveEntry).toHaveBeenCalledWith('s1', false);
  expect(screen.queryByText('눈빛 참고')).not.toBeOnTheScreen();
  expect(screen.getByRole('tab', { name: '저장한 영상 1' })).toBeOnTheScreen();
});

test('저장 풀기가 실패하면 목록을 다시 불러와 빠진 영상을 되돌린다', async () => {
  saveEntry.mockRejectedValue(Object.assign(new Error('offline'), { status: 500 }));
  await render(<SavedVideosScreen />);
  await screen.findByText('눈빛 참고');

  await fireEvent.press(screen.getAllByRole('button', { name: '저장' })[0]);

  expect(await screen.findByText('눈빛 참고')).toBeOnTheScreen();
  expect(listSaved).toHaveBeenCalledTimes(2);
});

test('저장 풀기가 실패하면 실패 이유를 보여 준다', async () => {
  saveEntry.mockRejectedValue(Object.assign(new Error('gone'), { status: 404 }));
  await render(<SavedVideosScreen />);
  await screen.findByText('눈빛 참고');

  await fireEvent.press(screen.getAllByRole('button', { name: '저장' })[0]);

  expect(await screen.findByText('이 영상은 더 이상 볼 수 없어요.')).toBeOnTheScreen();
});

test('저장한 영상이 없으면 빈 안내를 보여 준다', async () => {
  listSaved.mockResolvedValue({ entries: [], my_entry_count: 1, saved_count: 0, next_cursor: null });
  await render(<SavedVideosScreen />);

  expect(await screen.findByText('아직 저장한 영상이 없어요')).toBeOnTheScreen();
  expect(screen.getByText('챌린지에서 마음에 드는 연기를 저장해 보세요')).toBeOnTheScreen();
  expect(screen.getByRole('tab', { name: '저장한 영상 0' })).toBeOnTheScreen();
});

test('목록을 못 불러오면 실패 이유만 보여 주고 빈 안내는 띄우지 않는다', async () => {
  listSaved.mockRejectedValue(Object.assign(new Error('nf'), { status: 404 }));
  await render(<SavedVideosScreen />);

  expect(await screen.findByText('없는 챌린지예요.')).toBeOnTheScreen();
  expect(screen.queryByText('아직 저장한 영상이 없어요')).not.toBeOnTheScreen();
});

test('뒤로 버튼은 이전 화면으로 돌아간다', async () => {
  await render(<SavedVideosScreen />);
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  expect(mockRouter.back).toHaveBeenCalledTimes(1);
  await screen.findByText('눈빛 참고');
});

test('불러오기가 그 밖의 이유로 실패하면 InlineError 로 알리고 다시 시도로 다시 읽는다', async () => {
  listSaved.mockRejectedValueOnce(new ApiError(400, 'bad'));
  await render(<SavedVideosScreen />);
  expect(await screen.findByText('저장한 영상을 불러오지 못했어요')).toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
  expect(await screen.findByText('눈빛 참고')).toBeOnTheScreen();
  expect(screen.queryByText('저장한 영상을 불러오지 못했어요')).not.toBeOnTheScreen();
});

test('탭의 수는 받은 만큼이 아니라 전체 수이고, 끝까지 내리면 21번째부터 이어 받는다', async () => {
  const more = entryCard({ id: 's21', author: { name: '하린', user_id: 'u9', photo_url: null }, caption: '스물한 번째' });
  const entries = [savedA, savedB, ...Array.from({ length: 18 }, (_, i) => entryCard({ id: 's' + (i + 3) }))];
  const pending = Promise.withResolvers<void>();
  listSaved
    .mockResolvedValueOnce({ entries, my_entry_count: 34, saved_count: 21, next_cursor: 'cur-2' })
    .mockImplementationOnce(async () => {
      await pending.promise;
      return { entries: [savedB, more], my_entry_count: 34, saved_count: 21, next_cursor: null };
    });
  await render(<SavedVideosScreen />);
  expect(await screen.findByRole('tab', { name: '저장한 영상 21' })).toBeSelected();
  expect(screen.getByRole('tab', { name: '내 영상 34' })).toBeOnTheScreen();

  await fireEvent(screen.getByTestId('saved-videos-list'), 'endReached');
  await fireEvent(screen.getByTestId('saved-videos-list'), 'endReached');
  expect(listSaved).toHaveBeenCalledTimes(2);
  await act(async () => pending.resolve());
  // 2열 목록은 첫 10행까지만 그리므로 11행은 목록에 넘긴 데이터로 확인한다.
  await waitFor(() => expect(screen.getByTestId('saved-videos-list').props.data).toEqual([...entries, more]));
  expect(listSaved).toHaveBeenLastCalledWith('cur-2');
  expect(screen.getAllByText('3 · 민재')).toHaveLength(1);

  await fireEvent(screen.getByTestId('saved-videos-list'), 'endReached');
  expect(listSaved).toHaveBeenCalledTimes(2);
});

test('한 탭을 못 받아도 다른 탭은 보인다', async () => {
  listMine.mockRejectedValue(new ApiError(400, 'bad'));
  await render(<SavedVideosScreen />);
  expect(await screen.findByText('눈빛 참고')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('tab', { name: '내 영상 1' }));
  expect(screen.getByText('저장한 영상을 불러오지 못했어요')).toBeOnTheScreen();
});

/** api-request와 같이 화면용 GET만 보관한다. 모의 서버까지 간 요청만 센다. */
function videoServer() {
  const saved = jest.fn(async () => ({ entries: [savedA, savedB], my_entry_count: 1, saved_count: 2, next_cursor: null }));
  const mine = jest.fn(async () => ({ entries: [mineA], next_cursor: null }));
  const read = <T,>(path: string, ask: () => Promise<T>) => {
    const mode = keptMode();
    return mode ? keptRead(mode, path, path, ask, JSON.stringify) : ask();
  };
  listSaved.mockImplementation(() => read('/v2/me/saved-entries', saved));
  listMine.mockImplementation(() => read('/v2/me/challenge-entries', mine));
  return { saved, mine, calls: () => [saved.mock.calls.length, mine.mock.calls.length] };
}

test('열 때 두 목록을 받고 탭 전환과 30초 안 재진입은 재사용한다. 만료 뒤에는 지난 답부터 보인다', async () => {
  jest.useFakeTimers();
  try {
    const server = videoServer();
    const first = await render(<SavedVideosScreen />);
    await screen.findByText('눈빛 참고');
    expect(server.calls()).toEqual([1, 1]);
    await fireEvent.press(screen.getByRole('tab', { name: '내 영상 1' }));
    expect(await screen.findByText('첫 도전')).toBeOnTheScreen();
    expect(server.calls()).toEqual([1, 1]);
    await first.unmount();
    jest.setSystemTime(Date.now() + 29_000);
    const second = await render(<SavedVideosScreen />);
    await screen.findByText('눈빛 참고');
    expect(server.calls()).toEqual([1, 1]);
    await second.unmount();

    jest.setSystemTime(Date.now() + 2_000);
    const pending = Promise.withResolvers<void>();
    server.saved.mockImplementationOnce(async () => {
      await pending.promise;
      return { entries: [savedB], my_entry_count: 1, saved_count: 1, next_cursor: null };
    });
    await render(<SavedVideosScreen />);
    await screen.findByText('눈빛 참고');
    expect(server.calls()).toEqual([2, 2]);
    await act(async () => {
      pending.resolve();
      await jest.advanceTimersByTimeAsync(50);
    });
    expect(screen.queryByText('눈빛 참고')).not.toBeOnTheScreen();
    expect(screen.getByRole('tab', { name: '저장한 영상 1' })).toBeSelected();
    expect(server.calls()).toEqual([2, 2]);
  } finally {
    jest.useRealTimers();
  }
});

test.each([true, false])('저장 풀기는 응답 전에 반영하고 실패 때만 저장 목록을 다시 받는다 (성공 %s)', async (ok) => {
  const server = videoServer();
  const sent = Promise.withResolvers<void>();
  saveEntry.mockImplementationOnce(() => {
    dropTouched('/v2/entries/s1/save', sent.promise);
    return sent.promise;
  });
  await render(<SavedVideosScreen />);
  await screen.findByText('눈빛 참고');
  await fireEvent.press(screen.getAllByRole('button', { name: '저장' })[0]);
  expect(screen.queryByText('눈빛 참고')).not.toBeOnTheScreen();
  expect(screen.getByRole('tab', { name: '저장한 영상 1' })).toBeSelected();
  expect(server.calls()).toEqual([1, 1]);
  await act(async () => {
    if (ok) sent.resolve();
    else sent.reject(new ApiError(404, 'gone'));
  });
  expect(saveEntry).toHaveBeenCalledTimes(1);
  if (ok) {
    expect(screen.queryByText('눈빛 참고')).not.toBeOnTheScreen();
    expect(server.calls()).toEqual([1, 1]);
  } else {
    expect(await screen.findByText('이 영상은 더 이상 볼 수 없어요.')).toBeOnTheScreen();
    expect(await screen.findByText('눈빛 참고')).toBeOnTheScreen();
    expect(server.calls()).toEqual([2, 1]);
  }
});

test('다른 화면에서 저장을 바꾸거나 계정이 바뀌면 다시 열 때 첫 쪽을 새로 받는다', async () => {
  const server = videoServer();
  const first = await render(<SavedVideosScreen />);
  await screen.findByText('눈빛 참고');
  await first.unmount();
  dropTouched('/v2/entries/s1/save');
  server.saved.mockResolvedValue({ entries: [savedB], my_entry_count: 1, saved_count: 1, next_cursor: null });
  const second = await render(<SavedVideosScreen />);
  await screen.findByText('3 · 민재');
  expect(screen.queryByText('눈빛 참고')).not.toBeOnTheScreen();
  expect(server.calls()).toEqual([2, 2]);
  await second.unmount();
  resetLastReads();
  server.saved.mockResolvedValue({ entries: [], my_entry_count: 0, saved_count: 0, next_cursor: null });
  await render(<SavedVideosScreen />);
  await screen.findByText('아직 저장한 영상이 없어요');
  expect(screen.queryByText('3 · 민재')).not.toBeOnTheScreen();
  expect(server.calls()).toEqual([3, 3]);
});

test('프로필이 방금 받은 두 목록을 그대로 쓴다', async () => {
  const server = videoServer();
  await Promise.all([screenApi.listSavedEntries(), screenApi.listMyChallengeEntries()]);
  expect(server.calls()).toEqual([1, 1]);
  await render(<SavedVideosScreen />);
  await screen.findByText('눈빛 참고');
  expect(server.calls()).toEqual([1, 1]);
});

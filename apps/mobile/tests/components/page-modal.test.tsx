import { fireEvent, render, screen } from '@testing-library/react-native';
import { Platform, Text } from 'react-native';

import { ChallengeCommentsSheet } from '@/components/challenge-comments-sheet';
import { ChallengeReportSheet } from '@/components/challenge-report-sheet';
import { ImageViewer } from '@/components/community/post-images';
import { EntryShareSheet } from '@/components/entry-share-sheet';
import { PracticeVideoModal } from '@/components/practice-video-modal';

// iOS 의 전체 화면 창(Modal)은 열릴 때 아래 화면의 상태 줄 글자색을 붙잡고, 그 뒤에 바뀐 값만 따라간다. 바탕이 다른 창은
// 다 열린 뒤에 제 색을 정해야 흰 댓글 화면의 흰 시계, 검은 사진 화면의 검은 시계가 나오지 않는다(SOMA-1413).
jest.mock('expo-status-bar', () => ({ StatusBar: ({ style }: { style: string }) => <MockText>{`상태 줄 ${style}`}</MockText> }));
const MockText = Text;
jest.mock('expo-video', () => ({ useVideoPlayer: () => ({}), VideoView: () => null }));
jest.mock('expo-image', () => ({ Image: () => null }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({
  api: {
    listComments: jest.fn(() => new Promise(() => undefined)),
    getEntry: jest.fn(),
    requestShareFrame: jest.fn(),
    getShareFramePreview: jest.fn(() => new Promise(() => undefined)),
  },
}));
jest.mock('@/lib/challenge/share-files', () => ({ downloadShareVideo: jest.fn(), removeShareFile: jest.fn() }));
jest.mock('@/lib/challenge/share-native', () => ({
  isInstagramInstalled: jest.fn(() => new Promise(() => undefined)),
}));

const noop = () => undefined;
const modal = () => screen.container.queryAll((node) => typeof node.props.onRequestClose === 'function')[0];
const entry = { id: 'e1', is_mine: true, published_at: '2026-10-20T00:00:00Z', playback_url: 'https://v/1.mp4', authorName: '지성' };
const CASES = [
  ['챌린지 댓글(흰 바탕)', 'dark', <ChallengeCommentsSheet key="c" visible entryId="e1" count={0} onClose={noop} onReport={noop} onCountChange={noop} />],
  ['신고(흰 바탕)', 'dark', <ChallengeReportSheet key="r" visible target="entry" onClose={noop} onSubmit={noop} />],
  ['참여작 공유(흰 바탕)', 'dark', <EntryShareSheet key="s" visible entry={entry} line="대사" onClose={noop} />],
  ['연습 영상(검은 바탕)', 'light', <PracticeVideoModal key="v" uri="https://v/1.mp4" onClose={noop} />],
  ['사진 크게 보기(검은 바탕)', 'light', <ImageViewer key="i" images={[{ id: 'p1', url: 'https://i/1.jpg' } as never]} index={0} onClose={noop} />],
] as const;

test.each(CASES)('iOS %s 창은 다 열린 뒤에 상태 줄을 %s 로 정한다', async (_name, style, view) => {
  await render(view);
  expect(screen.queryByText(/^상태 줄/)).not.toBeOnTheScreen();
  await fireEvent(modal(), 'show');
  expect(screen.getByText(`상태 줄 ${style}`)).toBeOnTheScreen();
});

test.each(CASES)('안드로이드 %s 창은 상태 줄을 건드리지 않는다', async (_name, _style, view) => {
  const os = jest.replaceProperty(Platform, 'OS', 'android');
  await render(view);
  await fireEvent(modal(), 'show');
  expect(screen.queryByText(/^상태 줄/)).not.toBeOnTheScreen();
  os.restore();
});

test('iOS 창을 닫았다 다시 열면 또 다 열린 뒤에 정한다', async () => {
  const view = await render(<PracticeVideoModal uri="https://v/1.mp4" onClose={noop} />);
  await fireEvent(modal(), 'show');
  await view.rerender(<PracticeVideoModal uri={null} onClose={noop} />);
  await view.rerender(<PracticeVideoModal uri="https://v/1.mp4" onClose={noop} />);
  expect(screen.queryByText(/^상태 줄/)).not.toBeOnTheScreen();
  await fireEvent(modal(), 'show');
  expect(screen.getByText('상태 줄 light')).toBeOnTheScreen();
});

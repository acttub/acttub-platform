import { fireEvent, render, screen } from '@testing-library/react-native';

import { HomeUploadCard } from '@/components/home-upload-card';
import type { useWaitingUpload } from '@/hooks/use-waiting-upload';

let mockLimit: { visible: boolean; from: string; onRewarded?: () => void } | null = null;
jest.mock('@/components/pro-ui', () => ({
  CoachingLimitSheet: (props: typeof mockLimit) => {
    mockLimit = props;
    return null;
  },
}));

type Upload = ReturnType<typeof useWaitingUpload>;

const waiting = {
  owner: 'u1',
  pendingId: 'p1',
  requestId: 'r1',
  continueFrom: null,
  scene: { situation: '카페, 헤어지자는 말', character: '', goal: '' },
  blockage: { category: null, detail: null, note: '' },
  savedAt: 1,
};
const make = (video: NonNullable<Upload['card']>['video'], extra: Partial<Upload> = {}): Upload => ({
  card: { pendingId: 'p1', waiting, video },
  error: null,
  busy: false,
  limited: false,
  closeLimit: jest.fn(),
  retry: jest.fn(),
  begin: jest.fn(),
  dismiss: jest.fn(),
  ...extra,
});

describe('HomeUploadCard', () => {
  it('카드가 없으면 그리지 않는다', async () => {
    await render(<HomeUploadCard upload={{ ...make({ state: 'uploading' }), card: null }} />);
    expect(screen.queryByTestId('home-upload-card')).toBeNull();
  });

  it('올리는 중에는 제목과 안내만 보이고 진행 막대·버튼은 두지 않는다', async () => {
    await render(<HomeUploadCard upload={make({ state: 'uploading' })} />);
    expect(screen.getByText('올리는 중')).toBeTruthy();
    expect(screen.getByText('카페, 헤어지자는 말')).toBeTruthy();
    expect(screen.getByText('다 올라가면 바로 봐 드려요')).toBeTruthy();
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('다 올라가면 질문 받기를 눌러 코칭을 시작한다', async () => {
    const upload = make({ state: 'ready', videoId: 'v1' });
    await render(<HomeUploadCard upload={upload} />);
    await fireEvent.press(screen.getByText('영상 다 봤어요 · 질문 받기'));
    expect(upload.begin).toHaveBeenCalledTimes(1);
  });

  it('실패하면 다시 올리기 길을 준다', async () => {
    const upload = make({ state: 'failed', error: 'NetworkError' });
    await render(<HomeUploadCard upload={upload} />);
    expect(screen.getByText('올리기 실패')).toBeTruthy();
    await fireEvent.press(screen.getByText('다시 올리기'));
    expect(upload.retry).toHaveBeenCalledTimes(1);
  });

  it('시작 오류는 보조 줄 자리에 보인다', async () => {
    await render(<HomeUploadCard upload={make({ state: 'ready', videoId: 'v1' }, { error: '오늘은 여기까지예요' })} />);
    expect(screen.getByText('오늘은 여기까지예요')).toBeTruthy();
  });

  it('다시 올려도 안 되는 영상은 까닭을 보이고 확인만 받는다', async () => {
    const upload = make({ state: 'failed', error: 'video_too_long' });
    await render(<HomeUploadCard upload={upload} />);
    expect(screen.queryByText('다시 올리기')).toBeNull();
    await fireEvent.press(screen.getByText('확인'));
    expect(upload.dismiss).toHaveBeenCalledTimes(1);
  });

  it('기다리던 화면이 없는 만료 영상은 사라졌다고 알린다', async () => {
    const upload = make({ state: 'failed', error: 'expired' });
    await render(<HomeUploadCard upload={{ ...upload, card: { ...upload.card!, waiting: null } }} />);
    expect(screen.getByText('올리지 못한 영상')).toBeTruthy();
  });

  it('무료 한도면 한도 안내를 띄우고, 광고로 1회를 받으면 바로 다시 시작한다', async () => {
    const upload = make({ state: 'ready', videoId: 'v1' }, { limited: true });
    await render(<HomeUploadCard upload={upload} />);
    expect(mockLimit).toMatchObject({ visible: true, from: 'home_card' });
    mockLimit?.onRewarded?.();
    expect(upload.closeLimit).toHaveBeenCalledTimes(1);
    expect(upload.begin).toHaveBeenCalledTimes(1);
  });
});

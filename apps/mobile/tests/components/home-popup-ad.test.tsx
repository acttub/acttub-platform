import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { Linking } from 'react-native';

import { HomePopupAd } from '@/components/home-popup-ad';
import { api } from '@/lib/api';
import { notePosterShown, resetHomePopupForTest } from '@/lib/ads';
import { setFirstTimeState } from '@/lib/practice/first-time';

jest.mock('@react-navigation/native', () => ({ useIsFocused: () => true }));
jest.mock('@/lib/api', () => ({
  api: { getAdSlot: jest.fn(), recordAdEvent: jest.fn(() => Promise.resolve()) },
}));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('expo-image', () => ({
  Image: (props: object) => require('react').createElement(require('react-native').View, { ...props, testID: 'popup-ad-image' }),
}));

const getAdSlot = api.getAdSlot as jest.Mock;
const recordAdEvent = api.recordAdEvent as jest.Mock;

const DIRECT = {
  kind: 'DIRECT',
  slot: 'home_popup',
  size: 'POPUP',
  width: 300,
  height: 400,
  ad: {
    id: 'ad-kiss',
    image_url: 'https://cdn.example.com/kiss.png',
    headline: null,
    body: null,
    app_path: null,
    advertiser_name: '극예술연구회',
    link_url: 'https://example.com/kiss',
  },
  fallback: null,
};

let openURL: jest.SpyInstance;

beforeEach(() => {
  jest.clearAllMocks();
  openURL = jest.spyOn(Linking, 'openURL').mockResolvedValue(true);
  resetHomePopupForTest();
  setFirstTimeState('practiced');
});

afterEach(() => {
  jest.restoreAllMocks();
});

test('DIRECT 면 가운데 팝업으로 이미지·「광고」 표시·닫기를 띄우고, 이미지가 그려지면 노출을 한 번 남긴다', async () => {
  getAdSlot.mockResolvedValue(DIRECT);
  await render(<HomePopupAd posterDecision="none" />);
  const image = await screen.findByTestId('popup-ad-image');
  expect(getAdSlot).toHaveBeenCalledWith('home_popup');
  expect(screen.getByText('광고')).toBeOnTheScreen();
  expect(screen.getByText('자세히 보기')).toBeOnTheScreen();
  expect(screen.getByLabelText('닫기')).toBeOnTheScreen();
  expect(recordAdEvent).not.toHaveBeenCalled();
  await act(async () => image.props.onLoad());
  await act(async () => image.props.onLoad());
  expect(recordAdEvent.mock.calls).toEqual([['ad-kiss', 'home_popup', 'impression']]);
});

test('이미지를 누르면 클릭을 남기고 광고주 링크를 앱 밖으로 연 뒤 팝업을 닫는다', async () => {
  getAdSlot.mockResolvedValue(DIRECT);
  await render(<HomePopupAd posterDecision="none" />);
  await fireEvent.press(await screen.findByLabelText('광고 극예술연구회'));
  expect(recordAdEvent).toHaveBeenCalledWith('ad-kiss', 'home_popup', 'click');
  expect(openURL).toHaveBeenCalledWith('https://example.com/kiss');
  await waitFor(() => expect(screen.queryByTestId('popup-ad-image')).not.toBeOnTheScreen());
});

test('「자세히 보기」도 클릭을 남기고 링크를 연다, 닫기는 아무것도 남기지 않는다', async () => {
  getAdSlot.mockResolvedValue(DIRECT);
  const view = await render(<HomePopupAd posterDecision="none" />);
  await fireEvent.press(await screen.findByText('자세히 보기'));
  expect(recordAdEvent).toHaveBeenCalledWith('ad-kiss', 'home_popup', 'click');
  expect(openURL).toHaveBeenCalledWith('https://example.com/kiss');
  await view.unmount();

  jest.clearAllMocks();
  resetHomePopupForTest();
  await render(<HomePopupAd posterDecision="none" />);
  await fireEvent.press(await screen.findByLabelText('닫기'));
  await waitFor(() => expect(screen.queryByTestId('popup-ad-image')).not.toBeOnTheScreen());
  expect(recordAdEvent).not.toHaveBeenCalledWith('ad-kiss', 'home_popup', 'click');
  expect(openURL).not.toHaveBeenCalled();
});

test('NONE 이거나 받기에 실패하면 아무것도 띄우지 않는다', async () => {
  getAdSlot.mockResolvedValue({ ...DIRECT, kind: 'NONE', ad: null });
  const none = await render(<HomePopupAd posterDecision="none" />);
  await waitFor(() => expect(getAdSlot).toHaveBeenCalled());
  expect(none.toJSON()).toBeNull();
  await none.unmount();

  resetHomePopupForTest();
  getAdSlot.mockRejectedValue(new Error('offline'));
  const failed = await render(<HomePopupAd posterDecision="none" />);
  await waitFor(() => expect(getAdSlot).toHaveBeenCalledTimes(2));
  expect(failed.toJSON()).toBeNull();
});

test('공지 포스터가 정해지기 전·떴을 때는 묻지 않는다 — 두 팝업이 겹치지 않는다', async () => {
  getAdSlot.mockResolvedValue(DIRECT);
  const view = await render(<HomePopupAd posterDecision="pending" />);
  await view.rerender(<HomePopupAd posterDecision="shown" />);
  await act(async () => undefined);
  expect(getAdSlot).not.toHaveBeenCalled();

  // 포스터를 한 번 띄운 실행에서는 그 뒤 포스터가 없다고 정해져도 묻지 않는다
  notePosterShown();
  await view.rerender(<HomePopupAd posterDecision="none" />);
  await act(async () => undefined);
  expect(getAdSlot).not.toHaveBeenCalled();
  expect(view.toJSON()).toBeNull();
});

test('받는 동안 포스터가 떴으면 받은 광고를 띄우지 않는다', async () => {
  let resolve: (value: unknown) => void = () => undefined;
  getAdSlot.mockReturnValue(new Promise((r) => { resolve = r; }));
  const view = await render(<HomePopupAd posterDecision="none" />);
  notePosterShown();
  await act(async () => resolve(DIRECT));
  expect(view.toJSON()).toBeNull();
});

test('앱 실행 한 번에 한 번만 묻는다 — 홈을 다시 그려도 다시 묻지 않는다', async () => {
  getAdSlot.mockResolvedValue({ ...DIRECT, kind: 'NONE', ad: null });
  const first = await render(<HomePopupAd posterDecision="none" />);
  await waitFor(() => expect(getAdSlot).toHaveBeenCalledTimes(1));
  await first.unmount();
  await render(<HomePopupAd posterDecision="none" />);
  await act(async () => undefined);
  expect(getAdSlot).toHaveBeenCalledTimes(1);
});

test('다른 겹침이 떠 있거나 첫 사용자면 묻지 않는다', async () => {
  getAdSlot.mockResolvedValue(DIRECT);
  const view = await render(<HomePopupAd posterDecision="none" blocked />);
  await act(async () => undefined);
  expect(getAdSlot).not.toHaveBeenCalled();
  await view.unmount();

  setFirstTimeState('first');
  await render(<HomePopupAd posterDecision="none" />);
  await act(async () => undefined);
  expect(getAdSlot).not.toHaveBeenCalled();
});

test('열리고 닫힐 때 홈에 알린다 — 그동안 공지 포스터를 막는다', async () => {
  getAdSlot.mockResolvedValue(DIRECT);
  const onOpenChange = jest.fn();
  await render(<HomePopupAd posterDecision="none" onOpenChange={onOpenChange} />);
  await screen.findByTestId('popup-ad-image');
  expect(onOpenChange).toHaveBeenLastCalledWith(true);
  await fireEvent.press(screen.getByLabelText('닫기'));
  await waitFor(() => expect(onOpenChange).toHaveBeenLastCalledWith(false));
});

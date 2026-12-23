import { render } from '@testing-library/react-native';

import AuditionsRedirect from '@/app/auditions/index';

/**
 * 옛 오디션 화면 주소 `/auditions`(SOMA-1268) — 공고 목록은 커뮤니티 탭 「오디션」 분류로 옮겼다.
 * 이 주소로 저장된 우리 앱 광고·링크가 없는 화면을 열지 않게 그 분류로 넘긴다.
 */

let mockHref: unknown = null;
jest.mock('expo-router', () => ({
  Redirect: ({ href }: { href: unknown }) => {
    mockHref = href;
    return null;
  },
}));

test('커뮤니티 탭 「오디션」 분류로 넘긴다', async () => {
  await render(<AuditionsRedirect />);
  expect(mockHref).toEqual({ pathname: '/community', params: { section: 'auditions' } });
});

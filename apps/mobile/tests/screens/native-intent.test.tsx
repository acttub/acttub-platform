import { redirectSystemPath } from '@/app/+native-intent';
import { markEntryPath } from '@/lib/crashlytics';

jest.mock('@/lib/crashlytics', () => ({ markEntryPath: jest.fn() }));

const open = (path: string, initial = false) => redirectSystemPath({ path, initial });

describe('+native-intent', () => {
  beforeEach(() => jest.mocked(markEntryPath).mockClear());

  it('들어온 주소와 콜드 스타트 여부를 크래시 기록에 남긴다 — 없는 주소로 켜진 크래시가 화면 기록 없이 왔다(SOMA-1091)', () => {
    open('actingapp://somewhere?x=1', true);
    expect(markEntryPath).toHaveBeenCalledWith('actingapp://somewhere?x=1', true);
  });

  it.each([
    ['actingapp://entry/0b1c2d3e-aaaa-4bbb-8ccc-123456789012', '/entry/0b1c2d3e-aaaa-4bbb-8ccc-123456789012'],
    ['actingapp:///entry/12/', '/entry/12'],
    ['actingapp://invite?code=ABC234', '/invite?code=ABC234'],
    ['actingapp://invite', '/invite'],
    ['actingapp://analyzing?practiceId=p-1', '/analyzing?practiceId=p-1'],
    ['actingapp://community-post?id=0b1c2d3e-aaaa-4bbb-8ccc-123456789012', '/community-post?id=0b1c2d3e-aaaa-4bbb-8ccc-123456789012'],
    ['actingapp://ui-preview?go=coach', '/ui-preview?go=coach'],
  ])('바깥에 알려 준 주소는 연다: %s', (path, screen) => {
    expect(open(path)).toBe(screen);
    expect(open(path, true)).toBe(screen);
  });

  it('화면이 받기로 한 인자만 넘긴다', () => {
    expect(open('actingapp://invite?from=x&code=ABC234&next=%2Fsettings')).toBe('/invite?code=ABC234');
    expect(open('actingapp://community-post?id=0b1c2d3e-aaaa-4bbb-8ccc-123456789012&commentId=c1')).toBe('/community-post?id=0b1c2d3e-aaaa-4bbb-8ccc-123456789012');
    expect(open('actingapp://entry/12?own=1#top')).toBe('/entry/12');
    expect(open('actingapp://invite?code=%2Fsettings')).toBe('/invite');
  });

  it.each([
    'actingapp://',
    'actingapp://messages/new?userId=u-sky',
    'actingapp://messages/c1',
    'actingapp://community-new',
    'actingapp://community-post',
    'actingapp://community-post?id=12',
    'actingapp://community-post?id=0b1c2d3e-aaaa-4bbb-8ccc-123456789012%2Fedit',
    'actingapp://coaching-done?practiceId=p1',
    'actingapp://entry/12/other',
    'actingapp://%65ntry/12',
    '/consent',
    '/entry/../settings',
  ])('목록에 없는 주소는 홈으로 보낸다: %s', (path) => {
    expect(open(path)).toBe('/');
    expect(open(path, true)).toBe('/');
  });

  it.each(['actingapp://auth/naver?code=c&state=s', 'kakaoabc://oauth?code=c', 'https://acttub.com/messages/new'])(
    '로그인 SDK 와 다른 앱의 주소는 라우터가 열지 않고, 그 주소로 앱이 켜졌으면 홈이다: %s',
    (path) => {
      expect(open(path)).toBeNull();
      expect(open(path, true)).toBe('/');
    },
  );
});

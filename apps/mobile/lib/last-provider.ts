import { readSetting, saveSetting } from './device-settings.ts';
import { deviceStorage } from './device-storage.ts';
import { isLoginProvider, type LoginProvider } from './login-flow.ts';

/**
 * 마지막에 쓴 로그인 제공자 — 이 폰에만 기억한다(account.login). 서버는 관여하지 않는다.
 *
 * 로그아웃해도 남고, 앱을 지우면 사라진다. 그래서 계정 자료를 쓸어 내는 `acttub.` 접두사
 * (local-account-data) 밖에 둔다. 탈퇴처럼 계정이 사라질 때는 forget을 직접 부른다.
 */
const KEY = 'device.lastLoginProvider';

export const lastProviderStore = {
  async read(): Promise<LoginProvider | null> {
    const value = await readSetting(KEY);
    return isLoginProvider(value) ? value : null;
  },
  /** 강조는 부가 기능이라 저장에 실패해도 로그인을 막지 않는다. */
  remember: (provider: LoginProvider) => saveSetting(KEY, provider),
  async forget(): Promise<void> {
    try {
      await deviceStorage().removeItem(KEY);
    } catch {
      // 이미 없으면 그걸로 됐다.
    }
  },
};

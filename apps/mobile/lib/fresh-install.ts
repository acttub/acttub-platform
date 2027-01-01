type Storage = {
  getAllKeys(): Promise<readonly string[]>;
  setItem(key: string, value: string): Promise<void>;
};

/** 탈퇴 때 지우는 `acttub.` 밖에 둔다 — 지워지면 쓰던 폰을 새로 깐 것으로 본다. */
const INSTALLED_KEY = 'device.installed';

/**
 * 아이폰의 키체인은 앱을 지워도 남아, 다시 깔면 앞사람의 로그인이 살아난다. 새로 깐 첫 실행이면 남은 로그인을 지운다.
 * 기기 저장소는 앱과 함께 지워지므로, 값이 하나라도 있으면 쓰던 앱이다(업데이트한 사람은 로그아웃되지 않는다).
 * 저장소를 읽지 못하면 새로 깐 것으로 보지 않는다.
 */
export async function clearLoginOnFreshInstall(storage: Storage, clearLogin: () => Promise<void>): Promise<void> {
  try {
    const keys = await storage.getAllKeys();
    if (keys.length === 0) await clearLogin();
    if (!keys.includes(INSTALLED_KEY)) await storage.setItem(INSTALLED_KEY, '1');
  } catch {
    // 다음에 앱을 켤 때 다시 본다.
  }
}

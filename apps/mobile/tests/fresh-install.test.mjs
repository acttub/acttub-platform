import assert from 'node:assert/strict';
import test from 'node:test';

import { clearLoginOnFreshInstall } from '../lib/fresh-install.ts';

function phone(keys = [], fail = false) {
  const items = new Set(keys);
  let cleared = 0;
  const storage = {
    getAllKeys: async () => {
      if (fail) throw new Error('locked');
      return [...items];
    },
    setItem: async (key) => void items.add(key),
  };
  return { items, open: () => clearLoginOnFreshInstall(storage, async () => void (cleared += 1)), cleared: () => cleared };
}

test('account.login: 새로 깐 첫 실행에서만 남은 로그인을 지운다', async () => {
  const fresh = phone();
  await fresh.open();
  assert.equal(fresh.cleared(), 1);
  // 그 뒤에는 저장소에 다른 값이 없어도 쓰던 앱이다.
  await fresh.open();
  assert.equal(fresh.cleared(), 1);
});

test('account.login: 앱이 남긴 값이 하나라도 있으면 업데이트한 사람이라 로그인을 둔다', async () => {
  const updated = phone(['device.lastLoginProvider']);
  await updated.open();
  assert.equal(updated.cleared(), 0);
  // 탈퇴가 계정 자료를 모두 지워도 새로 깐 것으로 보지 않는다.
  updated.items.delete('device.lastLoginProvider');
  await updated.open();
  assert.equal(updated.cleared(), 0);
});

test('account.login: 기기 저장소를 읽지 못하면 로그인을 둔다', async () => {
  const locked = phone([], true);
  await locked.open();
  assert.equal(locked.cleared(), 0);
});

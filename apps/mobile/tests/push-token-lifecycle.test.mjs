import assert from 'node:assert/strict';
import test from 'node:test';

import { createPushTokenLifecycle } from '../lib/push-token-lifecycle.ts';

function memoryStorage() {
  const items = new Map();
  return {
    items,
    getItem: async (key) => items.get(key) ?? null,
    setItem: async (key, value) => void items.set(key, value),
    removeItem: async (key) => void items.delete(key),
  };
}

/** 기기에 적힌 이 폰의 토큰과 밀린 삭제. 키는 lib/push-token-lifecycle.ts 의 저장 자리다. */
const storedToken = (storage) => storage.items.get('acttub.push.token') ?? null;
const storedPendingDeletions = (storage) => JSON.parse(storage.items.get('device.pendingPushTokenDeletions') ?? '[]');

/** 서버 흉내. online=false면 비행기 모드처럼 모든 요청이 실패한다. */
function fakeServer() {
  const state = { online: true, tokens: new Map(), calls: [] };
  return {
    state,
    api: {
      register: async (token, platform, owner = 'current') => {
        state.calls.push(`POST ${token}`);
        if (!state.online) throw new TypeError('offline');
        state.tokens.set(token, owner);
        void platform;
      },
      unregister: async (token) => {
        state.calls.push(`DELETE ${token}`);
        if (!state.online) throw new TypeError('offline');
        state.tokens.delete(token);
      },
    },
  };
}

test('account.logout: 로그아웃의 첫 단계는 이 폰의 푸시 토큰을 서버에서 지우는 것이다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });
  await lifecycle.register('T1', 'ios');
  assert.equal(server.state.tokens.has('T1'), true);

  await lifecycle.detach();

  assert.equal(server.state.tokens.has('T1'), false);
  assert.equal(storedToken(storage), null);
  assert.deepEqual(storedPendingDeletions(storage), []);
});

test('account.logout: 비행기 모드에서 로그아웃하면 지우지 못한 토큰을 기기에 적어 두고, 네트워크가 돌아온 뒤 앱을 열면 서버에 그 폰의 토큰이 없다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });
  await lifecycle.register('T1', 'ios');

  server.state.online = false;
  await lifecycle.detach(); // 실패해도 던지지 않는다 — 로그아웃은 계속 간다.

  assert.equal(storedToken(storage), null);
  assert.deepEqual(storedPendingDeletions(storage), ['T1']);
  assert.equal(server.state.tokens.has('T1'), true);

  // 다음 실행. 같은 저장소로 새로 만든다 — 로그인 없이 다시 보낸다.
  server.state.online = true;
  const nextLaunch = createPushTokenLifecycle({ storage, api: server.api });
  await nextLaunch.flushPending();

  assert.equal(server.state.tokens.has('T1'), false);
  assert.deepEqual(storedPendingDeletions(storage), []);
});

test('account.logout: 서버 삭제를 기다리다 앱이 꺼져도 다음 실행이 그 토큰을 지운다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  await createPushTokenLifecycle({ storage, api: server.api }).register('T1', 'ios');
  // 응답이 오지 않는 사이 앱이 꺼진다.
  let asked;
  const sent = new Promise((resolve) => { asked = resolve; });
  const dying = createPushTokenLifecycle({ storage, api: { ...server.api, unregister: () => { asked(); return new Promise(() => {}); } } });
  void dying.detach();
  await sent;

  assert.equal(storedToken(storage), null);
  assert.deepEqual(storedPendingDeletions(storage), ['T1']);
  await createPushTokenLifecycle({ storage, api: server.api }).flushPending();
  assert.equal(server.state.tokens.has('T1'), false);
});

test('account.notification: 다음 실행의 재시도도 실패하면 밀린 삭제를 그대로 두고 그다음 실행에 다시 보낸다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });
  await lifecycle.register('T1', 'android');
  server.state.online = false;
  await lifecycle.detach();

  await lifecycle.flushPending();
  assert.deepEqual(storedPendingDeletions(storage), ['T1']);

  server.state.online = true;
  await lifecycle.flushPending();
  assert.deepEqual(storedPendingDeletions(storage), []);
});

test('account.notification: 새 로그인의 등록은 앞 회원의 밀린 삭제를 먼저 보낸 뒤에 한다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });
  await lifecycle.register('T1', 'ios');
  server.state.online = false;
  await lifecycle.detach();
  server.state.online = true;
  server.state.calls.length = 0;

  await lifecycle.register('T1', 'ios');

  assert.deepEqual(server.state.calls, ['DELETE T1', 'POST T1']);
  assert.equal(server.state.tokens.has('T1'), true);
});

test('account.logout: 등록의 답을 못 받았어도 로그아웃하면 그 토큰을 지운다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({
    storage,
    api: {
      ...server.api,
      register: async (...args) => {
        await server.api.register(...args);
        throw new TypeError('no response');
      },
    },
  });
  await assert.rejects(lifecycle.register('T1', 'ios'));
  assert.equal(server.state.tokens.has('T1'), true);

  await lifecycle.detach();
  assert.equal(server.state.tokens.has('T1'), false);
});

test('account.notification: 새 로그인으로 등록에 성공하면 그때까지 보내지 못한 삭제는 버려 새 회원의 등록을 지우지 않는다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });
  await lifecycle.register('T1', 'ios');
  server.state.online = false;
  await lifecycle.detach();
  server.state.online = true;

  // 다음 사람이 이 폰으로 로그인해 게이트를 통과했다. 같은 폰이라 토큰도 같다. 등록에 앞서 보낸 삭제는 또 실패한다.
  const { unregister } = server.api;
  server.api.unregister = async () => { throw new TypeError('offline'); };
  await lifecycle.register('T1', 'ios');
  server.api.unregister = unregister;
  assert.deepEqual(storedPendingDeletions(storage), []);

  await lifecycle.flushPending();
  assert.equal(server.state.tokens.has('T1'), true, '밀린 삭제가 새 등록을 지웠다');
});

test('account.notification: 등록에 실패하면 밀린 삭제는 남아 옛 계정의 토큰을 계속 지우려 한다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });
  await lifecycle.register('T1', 'ios');
  server.state.online = false;
  await lifecycle.detach();

  await assert.rejects(lifecycle.register('T1', 'ios'));

  assert.deepEqual(storedPendingDeletions(storage), ['T1']);
});

test('account.notification: 앱을 열 때의 재시도와 새 등록이 겹쳐도 삭제가 등록 뒤에 도착하지 않는다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });
  await lifecycle.register('T1', 'ios');
  server.state.online = false;
  await lifecycle.detach();
  server.state.online = true;
  server.state.calls.length = 0;

  // 앱을 열자마자 재시도가 시작되고, 끝나기 전에 로그인·게이트 통과로 등록이 불린다.
  const flushing = lifecycle.flushPending();
  const registering = lifecycle.register('T1', 'ios');
  await Promise.all([flushing, registering]);

  assert.deepEqual(server.state.calls, ['DELETE T1', 'POST T1']);
  assert.equal(server.state.tokens.has('T1'), true);
});

test('account.notification: 푸시 토글 둘을 다 꺼 서버가 토큰을 지웠으면 앱은 기록만 버리고 삭제를 또 보내지 않는다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });
  await lifecycle.register('T1', 'ios');
  server.state.calls.length = 0;

  await lifecycle.forget();

  assert.equal(storedToken(storage), null);
  assert.deepEqual(server.state.calls, []);
  assert.deepEqual(storedPendingDeletions(storage), []);
});

test('account.logout: 밀린 삭제는 계정 자료를 쓸어 내는 acttub. 접두사 밖에 적어 로그아웃 뒤에도 남는다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });
  await lifecycle.register('T1', 'ios');
  server.state.online = false;
  await lifecycle.detach();

  const pendingKeys = [...storage.items.keys()].filter((key) => storage.items.get(key)?.includes('T1'));
  assert.equal(pendingKeys.length, 1);
  assert.equal(pendingKeys[0].startsWith('acttub.'), false);
});

test('account.notification: 저장소가 깨져 있어도 로그아웃과 재시도는 던지지 않는다', async () => {
  const storage = memoryStorage();
  storage.items.set('device.pendingPushTokenDeletions', '깨진 값');
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });

  await lifecycle.flushPending();
  await lifecycle.detach();
  // 읽을 수 없는 기록은 밀린 삭제가 없는 것으로 본다 — 깨진 값을 토큰으로 보내지 않는다.
  assert.deepEqual(server.state.calls, []);
});

test('account.logout: 로그아웃의 토큰 삭제가 줄을 선 뒤에 도착한 옛 동기화의 등록은 서버에 가지 않는다 — 로그아웃 뒤 그 폰에 알림이 오지 않는다', async () => {
  const storage = memoryStorage();
  const server = fakeServer();
  const lifecycle = createPushTokenLifecycle({ storage, api: server.api });
  await lifecycle.register('T1', 'ios');
  let current = true;

  // 로그아웃의 첫 단계가 줄을 서고, 권한 창에서 늦게 돌아온 옛 동기화가 그 뒤에 등록을 건다.
  // 이때 액세스 토큰은 아직 기기에 있어 서버는 등록을 받아 준다.
  current = false;
  const detaching = lifecycle.detach();
  const registering = lifecycle.register('T1', 'ios', () => current);
  await Promise.all([detaching, registering]);

  assert.equal(server.state.tokens.has('T1'), false);
  assert.equal(storedToken(storage), null);
  assert.deepEqual(server.state.calls, ['POST T1', 'DELETE T1']);
});

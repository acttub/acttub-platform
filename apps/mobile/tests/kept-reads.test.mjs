import assert from 'node:assert/strict';
import test from 'node:test';

import { ApiError, NetworkError } from '../lib/api-request.ts';
import { dropKept, dropTouched, forScreen, keptMode, keptRead, onKeptChange, readKept, resetKeptReads } from '../lib/kept-reads.ts';
import { resetLastReads } from '../lib/last-reads.ts';

const POST = '/v2/community/posts/p1';
const settle = () => new Promise((resolve) => setImmediate(resolve));

/** 가짜 서버. said 를 바꾸면 다음 물음부터 그 답을 준다. 오류를 넣으면 던진다. */
function server(t) {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 1_000_000 });
  resetKeptReads();
  const state = { said: { body: '첫 글' }, asked: 0, told: 0 };
  t.after(onKeptChange(() => (state.told += 1)));
  const ask = async () => {
    state.asked += 1;
    if (state.said instanceof Error) throw state.said;
    return state.said;
  };
  /** 화면이 부른다. 바로 받은 답을 돌려주고, 뒤에서 새로 받는 것까지 끝낸다. */
  const read = async (path = POST, how = 'screen') => {
    const got = await keptRead(how, path, path, ask, JSON.stringify).catch((error) => error);
    await settle();
    t.mock.timers.tick(16);
    return got;
  };
  return { state, read, wait: (ms) => t.mock.timers.tick(ms) };
}

test('다시 열면 남은 답을 바로 주고 뒤에서 새로 받는다. 뜻이 달라졌을 때만 화면에 알린다', async (t) => {
  const { state, read, wait } = server(t);
  assert.deepEqual(await read(), { body: '첫 글' });
  assert.deepEqual([state.asked, state.told], [1, 0]);

  wait(2_000);
  assert.deepEqual(await read(), { body: '첫 글' });
  assert.deepEqual([state.asked, state.told], [2, 0], '같은 답이면 알리지 않는다');

  wait(2_000);
  state.said = { body: '고친 글' };
  assert.deepEqual(await read(), { body: '첫 글' }, '기다리지 않고 남은 답부터');
  assert.deepEqual([state.asked, state.told], [3, 1]);
  assert.deepEqual(await read(), { body: '고친 글' }, '알림을 받고 다시 읽으면 새 답이다');
  assert.equal(state.asked, 3, '방금 받은 답은 또 묻지 않는다');
});

test('목록은 30초, 그 밖에는 1.5초 안에 다시 열면 서버에 묻지 않는다', async (t) => {
  const { state, read, wait } = server(t);
  for (const [path, fresh] of [['/v2/community/posts?limit=20', 30_000], ['/v2/reading/scripts/s1/sessions', 30_000], [POST, 1_500]]) {
    state.asked = 0;
    await read(path);
    wait(fresh - 100);
    await read(path);
    assert.equal(state.asked, 1, path);
    wait(100);
    await read(path);
    assert.equal(state.asked, 2, path);
  }
});

test('미리 받기(ahead)는 방금 받은 답만 쓴다', async (t) => {
  const { state, read, wait } = server(t);
  await read();
  assert.deepEqual([(await read(POST, 'ahead')).body, state.asked], ['첫 글', 1]);
  wait(2_000);
  state.said = { body: '고친 글' };
  assert.deepEqual([(await read(POST, 'ahead')).body, state.asked], ['고친 글', 2]);
});

test('연결이 끊기면 남은 답을 그대로 두고, 서버가 없다고 답하면 그것을 새 답으로 친다', async (t) => {
  const { state, read, wait } = server(t);
  await read();
  wait(2_000);
  state.said = new NetworkError();
  assert.deepEqual(await read(), { body: '첫 글' });
  assert.equal(state.told, 0);
  wait(2_000);
  state.said = new ApiError(404, '없어요', 'post_not_found');
  assert.deepEqual(await read(), { body: '첫 글' });
  assert.equal(state.told, 1);
  assert.equal((await read()).status, 404);
});

test('403 은 남기지 않는다. 동의하거나 프로필을 채우면 바로 들어갈 수 있다', async (t) => {
  const { state, read, wait } = server(t);
  const list = '/v2/community/posts?limit=20';
  for (const code of ['consent_required', 'profile_required', 'account_deactivated', 'member_only']) {
    resetKeptReads();
    state.said = new ApiError(403, '아직 볼 수 없어요', code);
    assert.equal((await read(list)).code, code);
    state.said = { posts: [] };
    assert.deepEqual(await read(list), { posts: [] }, '30초를 기다리지 않는다');
    wait(31_000);
    state.said = new ApiError(403, '아직 볼 수 없어요', code);
    assert.deepEqual([await read(list), await read(list), state.told], [{ posts: [] }, { posts: [] }, 0], '보던 목록은 그대로다');
  }
});

test('임시 주소가 든 답은 5분까지만 먼저 보이고, 서명만 바뀐 것은 달라진 것으로 치지 않는다', async (t) => {
  const { state, read, wait } = server(t);
  const signed = (at) => ({ url: `https://files.example/a.mp4?X-Amz-Date=${at}&X-Amz-Signature=s${at}` });
  state.said = signed(1);
  await read();
  wait(4 * 60_000);
  state.said = signed(2);
  assert.deepEqual(await read(), signed(1));
  assert.equal(state.told, 0);
  wait(5 * 60_000 + 1);
  state.said = signed(3);
  assert.deepEqual(await read(), signed(3), '오래된 주소는 이미 닫혔을 수 있다');
});

test('앱이 서버를 바꾸면 그 영역의 답을 버린다. 모르는 쓰기는 모두 버리고, 화면과 상관없는 쓰기는 그대로 둔다', async (t) => {
  const { read, state } = server(t);
  const paths = { post: POST, message: '/v2/messages/conversations/c1/messages', count: '/v2/messages/unread-count', script: '/v2/reading/scripts/s1', alarm: '/v2/me/notifications' };
  for (const [write, gone] of [
    ['/v2/community/posts/p1/comments', ['post', 'message', 'count', 'script', 'alarm']],
    ['/v2/messages/conversations/c1/read', ['count']],
    ['/v2/messages/conversations/c1/messages', ['message', 'count']],
    ['/v2/me/notifications/read', ['alarm']],
    ['/v2/reading/sessions/r1/progress', ['script']],
    ['/v2/videos/intents/i1/complete', ['script']],
    ['/v2/videos/v1', ['post', 'message', 'count', 'script', 'alarm']],
    ['/v2/sample-scripts', []],
    ['/v2/sample-scripts/x1/revisions', []],
    ['/v2/sample-scripts/x1/save', ['post', 'message', 'count', 'script', 'alarm']],
    ['/v2/reading/voice', []],
    ['/v2/push-tokens', []],
    ['/v2/challenges/entries/e1/views', []],
  ]) {
    resetKeptReads();
    for (const path of Object.values(paths)) await read(path);
    dropTouched(write);
    const again = [];
    for (const [name, path] of Object.entries(paths)) {
      state.asked = 0;
      await read(path);
      if (state.asked) again.push(name);
    }
    assert.deepEqual(again, gone, write);
  }
});

test('쓰기를 보내거나 계정이 바뀌기 전에 물은 답은 늦게 와도 남기지 않는다', async (t) => {
  const { state, read } = server(t);
  for (const change of [() => dropTouched('/v2/community/posts/p1'), resetLastReads]) {
    resetKeptReads();
    let reply;
    const late = keptRead('screen', POST, POST, () => new Promise((resolve) => (reply = resolve)), JSON.stringify);
    change();
    reply({ body: '앞 사람이 물은 답' });
    await late;
    state.asked = 0;
    assert.deepEqual(await read(), { body: '첫 글' });
    assert.equal(state.asked, 1);
  }
});

/** 묻는 것마다 답을 손으로 돌려주는 서버. 화면은 남은 답을 먼저 받는다. */
async function manual(t, path) {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 1_000_000 });
  resetKeptReads();
  const asks = [];
  const state = { shown: null, told: 0 };
  const load = async () => {
    state.shown = await keptRead('screen', path, path, () => new Promise((resolve, reject) => asks.push({ resolve, reject })), JSON.stringify);
  };
  t.after(onKeptChange(() => ((state.told += 1), void load())));
  const run = async (step) => {
    step?.();
    await settle();
    t.mock.timers.tick(16);
    await settle();
  };
  await run(() => void load());
  await run(() => asks.shift().resolve('옛 답'));
  t.mock.timers.tick(2_000);
  await run(() => void load());
  assert.deepEqual([state.shown, asks.length], ['옛 답', 1], '남은 답을 먼저 주고 뒤에서 묻는다');
  return { state, asks, run };
}

/** 끝을 손으로 정하는 쓰기. */
function sending(path) {
  const end = {};
  dropTouched(path, new Promise((resolve, reject) => Object.assign(end, { ok: resolve, fail: () => reject(new NetworkError()) })));
  return end;
}

test('화면이 열리자마자 읽음을 보내도 뒤에서 받던 새 메시지를 버리지 않는다', async (t) => {
  const { state, asks, run } = await manual(t, '/v2/messages/conversations/c1/messages');
  const read = sending('/v2/messages/conversations/c1/read');
  await run(() => asks.shift().resolve('새 메시지'));
  await run(read.ok);
  assert.deepEqual([state.shown, state.told, asks.length], ['새 메시지', 1, 0]);
});

test('뒤에서 받는 사이 그 답을 건드린 쓰기가 있었으면, 쓰기가 끝난 뒤 한 번 다시 받아 알린다', async (t) => {
  for (const how of ['ok', 'fail']) {
    const { state, asks, run } = await manual(t, POST);
    const like = sending(`${POST}/likes`);
    await run(() => asks.shift().resolve('쓰기 앞의 답'));
    assert.deepEqual([state.shown, state.told, asks.length], ['옛 답', 0, 0], '쓰는 도중의 답은 그리지도, 묻지도 않는다');
    const again = sending(`${POST}/likes`);
    await run(like[how]);
    assert.equal(asks.length, 0, '그사이 또 보낸 쓰기도 기다린다');
    await run(again.ok);
    assert.equal(asks.length, 1);
    await run(() => asks.shift().resolve('쓰기 뒤의 답'));
    assert.deepEqual([state.shown, state.told, asks.length], ['쓰기 뒤의 답', 1, 0], '한 번 알리고 끝난다');
    t.mock.timers.reset();
  }
});

test('쓰기가 끝나기를 기다리는 사이 계정이 바뀌었으면 다시 묻지 않는다', async (t) => {
  const { state, asks, run } = await manual(t, POST);
  const like = sending(`${POST}/likes`);
  await run(() => asks.shift().resolve('앞 사람의 답'));
  resetLastReads();
  await run(like.ok);
  assert.deepEqual([state.shown, state.told, asks.length], ['옛 답', 0, 0]);
});

test('당겨서 새로고침하면 남은 답을 쓰지 않고, 그때 뒤에서 받던 답도 잃지 않는다', async (t) => {
  const { state, asks, run } = await manual(t, POST);
  dropKept();
  await run(() => asks.shift().resolve('당기기 앞의 답'));
  await run(() => asks.shift().resolve('새 답'));
  assert.deepEqual([state.shown, state.told, asks.length], ['새 답', 1, 0]);
});

test('남은 답을 쓰는 것은 그 안에서 바로 부른 요청뿐이다', () => {
  assert.equal(keptMode(), null);
  assert.equal(forScreen(keptMode), 'screen');
  assert.equal(readKept('ahead', keptMode), 'ahead');
  assert.throws(() => forScreen(() => { throw new Error('실패'); }));
  assert.equal(keptMode(), null, '실패해도 다음 요청에 번지지 않는다');
});

import assert from 'node:assert/strict';
import test from 'node:test';

import { ApiError, NetworkError } from '../lib/api-request.ts';
import { RETIRED_SEND_ATTEMPTS, closeProgressQueue, createProgressQueue, leavingSavesSettled, openProgressQueue, trackLeavingSave } from '../lib/reading/progress-queue.ts';

function server({ failFirst = 0, closed = false } = {}) {
  const state = { received: [], seq: 0, current: null, failures: failFirst };
  const send = async (body) => {
    if (state.failures > 0) {
      state.failures -= 1;
      throw new NetworkError();
    }
    if (closed) throw new ApiError(409, 'session_closed', 'session_closed', 'session_closed');
    state.received.push(body);
    if (body.progress_seq > state.seq) {
      state.seq = body.progress_seq;
      state.current = body.current_line_id ?? state.current;
    }
    return { current_line_id: state.current, elapsed_seconds: body.elapsed_seconds ?? 0, progress_seq: state.seq, status: 'in_progress' };
  };
  return { state, send };
}

const tick = () => new Promise((r) => setImmediate(r));

async function retry(t, q) {
  const done = q.flushed();
  await tick();
  t.mock.timers.tick(2_000);
  await done;
}

test('reading.session: 줄이 바뀔 때마다 순번을 1씩 늘려 진행을 저장한다', async () => {
  const { state, send } = server();
  const q = createProgressQueue({ send });
  q.push({ current_line_id: 'l2', elapsed_seconds: 3 });
  await q.flushed();
  q.push({ current_line_id: 'l4', elapsed_seconds: 7 });
  await q.flushed();
  assert.deepEqual(state.received.map((b) => [b.progress_seq, b.current_line_id]), [[1, 'l2'], [2, 'l4']]);
});

test('reading.session: 저장이 실패하면 기기는 계속 진행하고 마지막 위치를 들고 있다가 다음 저장 때 보낸다(합쳐서)', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const { state, send } = server({ failFirst: 1 });
  const q = createProgressQueue({ send });
  q.push({ current_line_id: 'l2', elapsed_seconds: 3 });
  q.push({ current_line_id: 'l4', elapsed_seconds: 8 });
  await retry(t, q);
  assert.equal(state.current, 'l4');
  assert.ok(state.received.length >= 1);
  assert.equal(state.received.at(-1).current_line_id, 'l4', '마지막 위치가 이긴다');
});

test('reading.session: 뒤늦게 온 옛 요청(seq 5)은 최신(seq 7)을 덮지 못한다 — 서버가 무시하고 큐도 낮은 순번을 만들지 않는다', async () => {
  const { state, send } = server();
  const q = createProgressQueue({ send });
  for (let i = 0; i < 7; i++) {
    q.push({ current_line_id: `l${i}` });
    await q.flushed();
  }
  assert.equal(state.seq, 7);
  const late = await send({ progress_seq: 5, current_line_id: 'l10' });
  assert.equal(late.current_line_id, 'l6');
  assert.equal(late.progress_seq, 7);
});

test('reading.session: completed 회차에 진행 저장은 409 session_closed 이고 큐는 버린다', async () => {
  const { send } = server({ closed: true });
  let closed = 0;
  const q = createProgressQueue({ send, onClosed: () => (closed += 1) });
  q.push({ current_line_id: 'l2' });
  await q.flushed();
  assert.equal(closed, 1);
});

test('reading.session: 읽는 동안은 15초에 한 번 모아 보내고, 완료와 멈춤, 나가기는 바로 보낸다', async (t) => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 1_000 });
  let hold = 15_000;
  const open = () => {
    const made = server();
    return { ...made.state, q: createProgressQueue({ send: made.send, holdMs: () => hold }) };
  };
  const lines = ({ received }) => received.map((b) => b.current_line_id);

  const read = open();
  for (const line of ['l1', 'l2', 'l3']) { read.q.push({ current_line_id: line }); await tick(); }
  assert.deepEqual(lines(read), ['l1'], '첫 줄은 바로');
  t.mock.timers.tick(14_999);
  await tick();
  assert.deepEqual(lines(read), ['l1']);
  t.mock.timers.tick(1);
  await tick();
  assert.deepEqual(lines(read), ['l1', 'l3'], '모은 것은 마지막 줄 하나로');
  read.q.push({ current_line_id: 'l4' });
  read.q.flush();
  await tick();
  assert.deepEqual(lines(read), ['l1', 'l3', 'l4'], '멈출 때');
  read.q.push({ current_line_id: 'l5', complete: true });
  await tick();
  assert.deepEqual(lines(read), ['l1', 'l3', 'l4', 'l5'], '완료');

  const left = open();
  for (const line of ['l1', 'l2']) { left.q.push({ current_line_id: line }); await tick(); }
  left.q.retire();
  await tick();
  assert.deepEqual(lines(left), ['l1', 'l2'], '나가기');

  // 고품질 목소리로 읽는 동안에는 0 이다. 서버가 지금 줄을 보고 어느 줄부터 만들지 정한다.
  hold = 0;
  const cloud = open();
  for (const line of ['l1', 'l2', 'l3']) { cloud.q.push({ current_line_id: line }); await tick(); }
  assert.deepEqual(lines(cloud), ['l1', 'l2', 'l3']);
});

test('reading.session: 완료 저장은 complete 와 말한 것(line_results)을 함께 싣는다', async () => {
  const { state, send } = server();
  const q = createProgressQueue({ send });
  q.push({ current_line_id: null, elapsed_seconds: 42, complete: true, line_results: [{ line_id: 'l1', said: '여기 있을 줄 알았어' }] });
  await q.flushed();
  assert.equal(state.received[0].complete, true);
  assert.deepEqual(state.received[0].line_results, [{ line_id: 'l1', said: '여기 있을 줄 알았어' }]);
  await tick();
});

function flakyServer() {
  const net = { online: false, seq: 3, status: 'in_progress', received: [], calls: 0 };
  const send = async (body) => {
    net.calls += 1;
    if (!net.online) throw new NetworkError();
    if (net.status === 'completed') throw new ApiError(409, 'session_closed', 'session_closed', 'session_closed');
    net.received.push(body);
    if (body.progress_seq > net.seq) {
      net.seq = body.progress_seq;
      if (body.complete) net.status = 'completed';
    }
    return { current_line_id: null, elapsed_seconds: 0, progress_seq: net.seq, status: net.status, different_lines: [] };
  };
  return { net, send };
}

test('reading.session: 끊긴 채 끝내고 나간 회차를 다시 열면 남은 완료 저장은 버리고 새 화면의 저장만 간다 — 409 로 튕기지 않는다', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const { net, send } = flakyServer();
  const first = openProgressQueue('S', { send, initialSeq: 3 });
  first.push({ current_line_id: null, complete: true, line_results: [{ line_id: 'l2', said: '하나' }] });
  await tick();
  t.mock.timers.tick(2_000);
  await tick();
  assert.equal(net.calls, 2);
  closeProgressQueue('S', first);

  let closed = 0;
  const second = openProgressQueue('S', { send, initialSeq: 3, onClosed: () => (closed += 1) });
  net.online = true;
  second.push({ current_line_id: 'l4', elapsed_seconds: 9 });
  await second.flushed();
  t.mock.timers.tick(60_000);
  await tick();
  second.push({ current_line_id: 'l6', elapsed_seconds: 12 });
  await second.flushed();

  assert.equal(closed, 0);
  assert.equal(net.status, 'in_progress');
  assert.deepEqual(net.received.map((b) => [b.current_line_id, b.complete ?? false]), [['l4', false], ['l6', false]]);
  closeProgressQueue('S', second);
});

test('reading.session: 화면을 떠난 뒤에도 보내는 완료 저장은 끊긴 채면 정해진 횟수만 다시 보내고 그만둔다', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const { net, send } = flakyServer();
  const q = openProgressQueue('T', { send });
  q.push({ current_line_id: null, complete: true });
  await tick();
  closeProgressQueue('T', q);
  for (let i = 1; i < RETIRED_SEND_ATTEMPTS; i++) {
    t.mock.timers.tick(Math.min(30_000, 2_000 * 2 ** (i - 1)) - 1);
    await tick();
    assert.equal(net.calls, i);
    t.mock.timers.tick(1);
    await tick();
    assert.equal(net.calls, i + 1);
  }
  await q.flushed();
  const calls = net.calls;
  t.mock.timers.tick(60_000);
  await tick();
  assert.equal(net.calls, calls, '그만둔 뒤에는 보내지 않는다');
  assert.equal(calls, RETIRED_SEND_ATTEMPTS);
});

test('reading.session: 다른 기기에서 더 나아가 서버가 저장을 무시하면 그 순번보다 큰 번호로 다시 보낸다', async () => {
  const { state, send } = server();
  state.seq = 9;
  const q = createProgressQueue({ send, initialSeq: 3 });
  q.push({ current_line_id: null, complete: true, line_results: [{ line_id: 'l1', said: '하나' }] });
  await q.flushed();
  assert.deepEqual(state.received.map((b) => [b.progress_seq, b.complete, b.line_results.length]), [[4, true, 1], [10, true, 1]]);
  assert.equal(state.seq, 10);
});

test('reading.session: 이미 저장된 줄의 말한 것은 다시 보내지 않고, 다시 말한 줄과 저장에 실패한 줄은 보낸다', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const { state, send } = server();
  const q = createProgressQueue({ send });
  const said = (...rows) => rows.map(([line_id, text]) => ({ line_id, said: text }));
  q.push({ current_line_id: 'l2', line_results: said(['l1', '하나']) });
  await q.flushed();
  state.failures = 1;
  q.push({ current_line_id: 'l3', line_results: said(['l1', '하나'], ['l2', '둘']) });
  await retry(t, q);
  q.push({ current_line_id: null, complete: true, line_results: said(['l1', '다시 하나'], ['l2', '둘']) });
  await q.flushed();
  assert.deepEqual(state.received.map((b) => b.line_results), [said(['l1', '하나']), said(['l2', '둘']), said(['l1', '다시 하나'])]);
});

test('reading.session: 완료 저장은 보내기 전에 기기에 적고, 닿거나 다시 보내도 소용없으면 지운다. 중간 위치는 적지 않는다', async () => {
  const run = async (send) => {
    const log = [];
    const q = createProgressQueue({ send, initialSeq: 3, completion: { keep: (body) => log.push(body), clear: () => log.push('clear') } });
    q.push({ current_line_id: 'l2' });
    q.push({ current_line_id: null, complete: true, line_results: [] });
    for (let i = 0; i < 5; i++) await tick();
    q.dispose();
    return log;
  };
  const kept = (progress_seq) => ({ progress_seq, current_line_id: null, complete: true, line_results: [] });
  assert.deepEqual(await run(server().send), [kept(5), 'clear']);
  assert.deepEqual(await run(server({ closed: true }).send), [kept(5), 'clear']);
  assert.deepEqual(await run(server({ failFirst: 9 }).send), [kept(5)]);
});

test('reading.session: 회차를 다시 열면 기기에 적어 둔 완료 저장을 지운다', () => {
  let cleared = 0;
  const q = openProgressQueue('U', { send: server().send, completion: { keep: () => undefined, clear: () => (cleared += 1) } });
  assert.equal(cleared, 1);
  closeProgressQueue('U', q);
});

test('reading.progress: 나가기 뒤 저장 — 기다릴 게 없으면 null, 있으면 끝난 뒤(실패해도) 풀린다', async () => {
  assert.equal(leavingSavesSettled(), null);
  let finish;
  trackLeavingSave(new Promise((r) => { finish = r; }));
  trackLeavingSave(Promise.reject(new Error('offline')));
  const settled = leavingSavesSettled();
  assert.ok(settled);
  let done = false;
  void settled.then(() => { done = true; });
  await new Promise((r) => setTimeout(r, 10));
  assert.equal(done, false);
  finish();
  await settled;
  await new Promise((r) => setTimeout(r, 0));
  assert.equal(leavingSavesSettled(), null);
});

test('reading.progress: 나간 회차의 저장을 8초까지만 기다리고 저장 자체는 멈추지 않는다', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  let finish;
  trackLeavingSave(new Promise((resolve) => { finish = resolve; }));
  let finished = false;
  const settled = leavingSavesSettled().then(() => { finished = true; });
  t.mock.timers.tick(7999);
  await tick();
  assert.equal(finished, false);
  t.mock.timers.tick(1);
  await settled;
  assert.ok(leavingSavesSettled(), '저장은 아직 끝나지 않았다');
  finish();
  await tick();
  assert.equal(leavingSavesSettled(), null);
});

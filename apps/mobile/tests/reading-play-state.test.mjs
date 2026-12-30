import assert from 'node:assert/strict';
import test from 'node:test';

import { currentVad } from '../lib/reading/vad.ts';
import { RECORDING_MAX_MS } from '../lib/reading/recording-plan.ts';
import { createRun } from '../lib/reading/session-run.ts';
import { createPlay, elapsedAt, nextPlay } from '../lib/reading/play-state.ts';

const D = (role, text) => ({ type: 'dialogue', role, text });
const PARTNER = '왜 이제 왔어';
const MINE = '미안해 차가 너무 막혔어';

/** 사건을 넣고 할 일을 모은다. 차례 안의 사건은 지금 차례 번호를 단다. */
function player(options = {}) {
  const { lines = [D('윤서', PARTNER), D('태오', MINE), D('윤서', '괜찮아'), D('태오', '정말 미안해')], stt = true, start = true, hold = null, ...rules } = options;
  const run = createRun({ lines, lineIds: lines.map((_, i) => `l${i}`), myRoles: ['태오'], startIndex: 0, endIndex: lines.length - 1, monologue: rules.monologue });
  let now = 1_000;
  let state = createPlay(run, { advance: 'silence', record: true, monologue: false, listenAll: false, ...rules }, now);
  let done = [];
  const p = {
    get state() {
      return state;
    },
    /** 지난번 뒤로 시킨 일. */
    take(name) {
      const taken = done.filter((e) => e.do === name);
      done = [];
      return taken;
    },
    send(type, data = {}) {
      const [next, effects] = nextPlay(state, { type, ...data }, now);
      state = next;
      done.push(...effects);
      return p;
    },
    turn: (type, data = {}) => p.send(type, { turn: state.turn, ...data }),
    wait(ms) {
      now += ms;
      return p;
    },
    now: () => now,
    /** 상대 줄을 다 읽어 내 차례를 열고 받아쓰기를 켠다. */
    toMine() {
      return p.turn('spoken').turn('opened', { ok: true, stt }).wait(1_000);
    },
  };
  p.send('settings', { stt, pauseMs: 2_000 });
  if (start) p.send('start', { hold, engine: 'device_voice', readsDirections: false });
  return p;
}
const end = { event: 'speech_end', sttFailed: false };

test('reading.session: 상대 줄을 다 읽으면 내 차례를 열고, 다 말하고 멈추면 거둔 뒤에 넘긴다', () => {
  const p = player();
  assert.deepEqual(p.take('open').map((e) => e.stage), ['partner']);
  p.toMine();
  assert.deepEqual(p.take('open').map((e) => e.stage), ['mine']);

  p.turn('said', { text: MINE }).turn('vad', end);
  assert.deepEqual(p.take('collect'), [{ do: 'collect', keep: true }]);
  assert.equal(p.state.run.index, 1, '거두기 전에는 넘기지 않는다');

  p.turn('collected', { text: MINE });
  assert.equal(p.state.run.index, 2);
  const [save] = p.take('save');
  assert.deepEqual([save.body.current_line_id, save.body.line_results], ['l2', [{ line_id: 'l1', said: MINE }]]);
});

test('reading.session: 말 끝과 [다음]이 겹쳐도 한 차례는 한 번만 거둔다', () => {
  const p = player().toMine();
  p.turn('said', { text: MINE }).turn('vad', end).send('next').turn('timer', { name: 'stable' });
  assert.equal(p.take('collect').length, 1);
});

test('reading.session: 지난 차례에서 늦게 온 것은 새로 연 차례에 닿지 않는다', () => {
  const p = player().toMine();
  p.turn('said', { text: MINE }).turn('vad', end);
  const old = p.state.turn;
  p.send('pause', { cut: false }).send('resume').turn('opened', { ok: true, stt: true });
  const before = p.state;
  assert.equal(before.run.index, 1);

  for (const [type, data] of [['collected', { text: MINE }], ['vad', end], ['said', { text: '옛말' }], ['timer', { name: 'stable' }], ['stt_end', {}]]) p.send(type, { turn: old, ...data });
  assert.equal(p.state, before);
});

test('reading.session: 멈춘 동안 온 것은 버리고, 이어서는 그 줄을 처음부터 다시 한다', () => {
  const p = player();
  const { turn } = p.state;
  p.send('pause', { cut: true });
  assert.deepEqual([p.state.stage, p.state.interrupted], ['none', true]);
  p.send('spoken', { turn });
  assert.equal(p.state.run.index, 0);
  p.take();
  p.send('resume');
  assert.deepEqual(p.take('open').map((e) => e.stage), ['partner']);
  assert.ok(p.state.turn > turn);
});

test('reading.session: 받아쓴 글이 모자라면 말 끝에도 기다리고, 늦게 온 글이 차면 넘긴다', () => {
  const p = player().toMine();
  p.turn('said', { text: '미안해' }).turn('vad', end);
  assert.equal(p.take('collect').length, 0);

  p.turn('said', { text: MINE });
  const late = p.take('timer').filter((e) => e.name === 'late').at(-1);
  assert.ok(late.ms > 0);
  p.turn('timer', { name: 'late' });
  assert.equal(p.take('collect').length, 1);
});

test('reading.session: 대사 보기를 고르는 동안에는 넘기지 않고, 닫으면 침묵을 한 번 더 잰 뒤 넘긴다', () => {
  const p = player().toMine();
  p.send('open_sheet').turn('said', { text: MINE }).turn('vad', end);
  assert.equal(p.take('collect').length, 0);

  p.send('release');
  assert.deepEqual(p.take('timer'), [{ do: 'timer', name: 'again', ms: currentVad().silenceMs }]);
  p.turn('timer', { name: 'again' });
  assert.equal(p.take('collect').length, 1);
});

test('reading.session: 녹음 3분이면 거두고 그 줄에 머물며, [다음]은 같은 녹음을 다시 올리지 않는다', () => {
  const p = player().toMine();
  assert.deepEqual(p.take('timer').filter((e) => e.name === 'limit').map((e) => e.ms), [RECORDING_MAX_MS]);
  p.turn('timer', { name: 'limit' });
  assert.deepEqual(p.take('collect'), [{ do: 'collect', keep: true }]);
  p.turn('collected', { text: '' });
  assert.deepEqual([p.state.run.index, p.state.note], [1, 'limit']);

  p.send('next');
  assert.deepEqual(p.take('collect'), [{ do: 'collect', keep: false }]);
});

test('reading.session: 「원문 보기」는 그 차례에만 든다', () => {
  const p = player().toMine();
  p.send('aid', { aid: 'original' }).send('next').turn('collected', { text: '' });
  assert.equal(p.state.aid, 'none');
});

test('reading.session: 시간은 멈춘 동안과 [시작] 전에는 흐르지 않고, 받아쓴 글이 와도 진행은 바뀌지 않는다', () => {
  const p = player({ hold: 'tip' });
  p.wait(5_000);
  assert.equal(elapsedAt(p.state, p.now()), 0);

  p.send('release').wait(2_000).toMine();
  const { run } = p.state;
  p.turn('said', { text: '미안해' }).wait(500);
  assert.equal(p.state.run, run);
  assert.equal(elapsedAt(p.state, p.now()), 3_500);

  p.send('pause', { cut: false }).wait(60_000).send('resume').wait(1_000);
  assert.equal(elapsedAt(p.state, p.now()), 4_500);
});

test('reading.session: 소리 낼 글자가 없는 내 줄은 마이크를 켜지 않고 쉬었다 넘긴다', () => {
  const p = player({ lines: [D('태오', '...'), D('윤서', PARTNER)] });
  assert.equal(p.take('open').length, 0);
  p.turn('timer', { name: 'rest' });
  assert.equal(p.state.run.index, 1);
});

test('reading.session: 다음 대사 앞의 지문을 띄운 동안에는 읽지도 듣지도 않고, 그 줄에서 한 번만 띄운다', () => {
  const p = player({ lines: [D('윤서', PARTNER), { type: 'direction', text: '문이 닫힌다' }, D('태오', MINE)] });
  p.take();
  p.turn('spoken');
  assert.equal(p.state.stage, 'beat');
  assert.equal(p.take('open').length, 0);
  p.send('pause', { cut: false }).send('resume').turn('timer', { name: 'rest' });
  assert.deepEqual(p.take('open').map((e) => e.stage), ['mine']);
  p.send('pause', { cut: false }).send('resume');
  assert.equal(p.state.stage, 'mine');
});

const SOLO = { lines: [D('태오', '첫 문장입니다'), D('태오', '둘째 문장입니다'), D('태오', '셋째 문장입니다')], monologue: true };

test('reading.session: 독백은 인식기가 끝나면 그 조각을 거둔 뒤에 새로 듣고, 받아쓴 글은 이어진다', () => {
  const p = player(SOLO);
  p.turn('opened', { ok: true, stt: true }).turn('said', { text: '첫 문장입니다' });
  p.take();
  p.turn('stt_end').turn('timer', { name: 'limit' });
  assert.equal(p.take('collect_piece').length, 1);
  p.send('piece', { text: '첫 문장입니다' });
  assert.deepEqual(p.take('open').map((e) => e.stage), ['monologue']);
  p.turn('said', { text: '둘째 문장입니다' });
  assert.equal(p.state.said, '첫 문장입니다 둘째 문장입니다');
});

test('reading.session: 독백을 거두는 사이 멈췄다 이어도 앞 조각이 끝난 뒤에 한 번만 연다', () => {
  const p = player(SOLO);
  p.turn('opened', { ok: true, stt: true });
  p.take();
  p.send('pause', { cut: false }).send('resume');
  assert.equal(p.state.stage, 'monologue');
  assert.equal(p.take('open').length, 0);
  p.send('piece', { text: '' });
  assert.equal(p.take('open').length, 1);
});

test('reading.session: 독백 [끝내기]는 거둔 글까지 맞춰 끝내고, 그사이 나가면 끝내지 않고 위치만 남긴다', () => {
  const toFinish = () => {
    const p = player(SOLO);
    p.turn('opened', { ok: true, stt: true }).wait(1_000).send('next');
    p.take();
    return p;
  };
  const finished = toFinish().send('piece', { text: '첫 문장입니다' });
  assert.deepEqual(finished.state.ended, { counted: true, early: false });
  assert.equal(finished.state.monoResult.said.l0, '첫 문장입니다');
  assert.equal(finished.take('finish').length, 1);

  const left = toFinish().send('leave').send('piece', { text: '첫 문장입니다' });
  assert.equal(left.state.ended, null);
  assert.equal(left.take('save').at(-1).body.complete, false);
});

test('reading.session: 멈춘 채 그만하면 내 대사를 읽은 회차만 완료로 보낸다', () => {
  const unread = player().send('pause', { cut: false });
  unread.take();
  unread.send('stop');
  assert.deepEqual(unread.state.ended, { counted: false, early: true });
  assert.deepEqual(unread.take('save').map((e) => e.body.complete), [false]);

  const read = player().toMine();
  read.send('next').turn('collected', { text: MINE }).send('pause', { cut: false });
  read.take();
  read.send('stop');
  assert.deepEqual(read.state.ended, { counted: true, early: true });
  assert.deepEqual(read.take('save').map((e) => e.body.complete), [true]);
});

test('reading.session: 줄이 막 바뀐 직후의 [다음]은 두 번 누름으로 보고 받지 않는다', () => {
  const p = player();
  p.wait(1_000).send('next').send('next');
  assert.equal(p.state.run.index, 1);
  assert.equal(p.take('collect').length, 0);
});

test('reading.session: 서버가 회차를 닫으면 차례를 닫고, 끝낸 뒤의 닫힘은 완료 화면을 그대로 둔다', () => {
  const open = player().send('closed');
  assert.deepEqual([open.state.closed, open.state.stage], [true, 'none']);

  const ended = player().send('pause', { cut: false }).send('stop').send('closed');
  assert.equal(ended.state.closed, false);
});

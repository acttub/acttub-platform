import assert from 'node:assert/strict';
import test from 'node:test';

import { discardOnExit } from '../lib/reading/session-run.ts';


test('reading.session: [시작] 전에 나가면 이번 회차를 남기지 않는다(새 회차·녹음 없음일 때만)', () => {
  assert.equal(discardOnExit({ started: false, progressSeq: 0, recordingCount: 0, closed: false }), true);
  assert.equal(discardOnExit({ started: true, progressSeq: 0, recordingCount: 0, closed: false }), false, '시작했으면 남긴다');
  assert.equal(discardOnExit({ started: false, progressSeq: 3, recordingCount: 0, closed: false }), false, '이어하기 회차는 남긴다');
  assert.equal(discardOnExit({ started: false, progressSeq: 0, recordingCount: 1, closed: false }), false, '녹음이 있으면 남긴다');
  assert.equal(discardOnExit({ started: false, progressSeq: 0, recordingCount: 0, closed: true }), false, '서버가 닫은 회차는 건드리지 않는다');
});

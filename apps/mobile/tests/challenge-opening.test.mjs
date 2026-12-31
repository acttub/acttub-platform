import assert from 'node:assert/strict';
import test from 'node:test';

import { openEntry, takeOpeningEntry } from '../lib/challenge/opening.ts';

const NOW = Date.UTC(2026, 11, 25, 3, 0, 0);
const url = (time) => `https://files.example/e1.mp4?X-Amz-Date=20261225T${time}Z&X-Amz-Signature=s`;
const entry = (time) => ({ id: 'e1', playback_url: url(time) });

test('누른 카드의 영상은 재생 주소가 9분 안에 만들어졌을 때 한 번만 먼저 튼다', (t) => {
  t.mock.timers.enable({ apis: ['Date'], now: NOW });
  openEntry(entry('025500'));
  assert.deepEqual(takeOpeningEntry('e1'), { is_new: false, ...entry('025500'), received_at: NOW - 5 * 60_000 });
  assert.equal(takeOpeningEntry('e1'), null, '한 번 꺼내면 없다');

  openEntry(entry('025100'));
  assert.equal(takeOpeningEntry('e1'), null, '주소가 곧 닫힌다');
  openEntry(entry('025500'));
  assert.equal(takeOpeningEntry('e2'), null, '다른 영상을 열었다');
  openEntry({ id: 'e1', playback_url: null });
  assert.equal(takeOpeningEntry('e1'), null, '재생할 주소가 없다');
  openEntry({ id: 'e1', playback_url: 'https://files.example/e1.mp4' });
  assert.equal(takeOpeningEntry('e1'), null, '언제 만든 주소인지 모르면 오래된 것으로 친다');
});

test('챌린지 안에서 연 카드는 대사 번호를 붙이고 저장한 영상은 참여작 번호만 넘긴다', (t) => {
  t.mock.timers.enable({ apis: ['Date'], now: NOW });
  assert.deepEqual(openEntry(entry('025500'), 'c1'), {
    pathname: '/challenge-play', params: { id: 'c1', entryId: 'e1' },
  });
  assert.deepEqual(openEntry(entry('025500')), {
    pathname: '/challenge-play', params: { entryId: 'e1' },
  });
  assert.equal(takeOpeningEntry('e2'), null);
  assert.equal(takeOpeningEntry('e1'), null, '다른 영상을 열었을 때도 이전 카드는 비운다');
});

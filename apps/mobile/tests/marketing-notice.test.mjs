import assert from 'node:assert/strict';
import test from 'node:test';

import { showMarketingNotice, subscribeMarketingNotice } from '../lib/marketing-notice.ts';

const notice = { title: 't', sender: 'Acttub', date: '2026.10.21', rows: [], message: 'm' };

test('account.consent: 처리 결과는 듣고 있는 자리에만 가고, 그만 들으면 받지 않는다', () => {
  const got = [];
  const stop = subscribeMarketingNotice((n) => got.push(n));
  showMarketingNotice(notice);
  stop();
  showMarketingNotice(notice);
  assert.deepEqual(got, [notice]);
});

test('알림 중 해제한 구독은 건너뛰고 새 구독은 기존 구독 다음에 한 번만 받는다', () => {
  const seen = [];
  const last = (value) => seen.push(['추가', value]);
  let stopLast;
  const stopFirst = subscribeMarketingNotice((value) => {
    seen.push(['처음', value]);
    stopRemoved();
    stopLast = subscribeMarketingNotice(last);
  });
  const stopRemoved = subscribeMarketingNotice(() => assert.fail('이미 해제한 구독'));
  const stopNext = subscribeMarketingNotice((value) => seen.push(['기존', value]));
  showMarketingNotice(notice);
  showMarketingNotice(notice);
  const expected = [['처음', notice], ['기존', notice], ['추가', notice]];
  assert.deepEqual(seen, [...expected, ...expected]);
  stopFirst();
  stopNext();
  stopLast();
});

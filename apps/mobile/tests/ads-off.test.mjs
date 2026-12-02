import assert from 'node:assert/strict';
import test from 'node:test';
import { adsOffFor, resetAdsOffForTest, subscribeAdsOff, turnOffAdsFor } from '../lib/ads-off.ts';

test('Pro 가 된 계정을 한 번만 알리고, 빈 계정은 무시한다', () => {
  resetAdsOffForTest();
  let calls = 0;
  const off = subscribeAdsOff(() => (calls += 1));
  turnOffAdsFor(null);
  assert.equal(adsOffFor(), null);
  turnOffAdsFor('u1');
  turnOffAdsFor('u1');
  assert.equal(adsOffFor(), 'u1');
  assert.equal(calls, 1);
  off();
  turnOffAdsFor('u2');
  assert.equal(calls, 1);
});

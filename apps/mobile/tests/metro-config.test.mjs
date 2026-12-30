import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import test from 'node:test';

const { resolver } = createRequire(import.meta.url)('../metro.config.js');

const WEB_BILLING = '@revenuecat/purchases-js-hybrid-mappings';
/** Metro 가 넘기는 맥락 흉내 — 본래 찾기는 부른 이름을 그대로 돌려준다. */
const resolve = (name, platform, dev) =>
  resolver.resolveRequest({ dev, resolveRequest: (_context, asked) => ({ type: 'sourceFile', filePath: asked }) }, name, platform);

test('배포용 iOS·안드로이드 묶음은 웹 결제 코드를 빈 모듈로 바꾼다', () => {
  assert.deepEqual(resolve(WEB_BILLING, 'ios', false), { type: 'empty' });
  assert.deepEqual(resolve(WEB_BILLING, 'android', false), { type: 'empty' });
});

test('Expo Go 로 여는 개발용 묶음과 웹 묶음은 웹 결제 코드를 그대로 쓴다', () => {
  assert.equal(resolve(WEB_BILLING, 'ios', true).filePath, WEB_BILLING);
  assert.equal(resolve(WEB_BILLING, 'web', false).filePath, WEB_BILLING);
});

test('앱 결제 라이브러리와 다른 패키지는 그대로 찾는다', () => {
  assert.equal(resolve('react-native-purchases', 'ios', false).filePath, 'react-native-purchases');
});

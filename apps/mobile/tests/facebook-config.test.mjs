import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';

const require = createRequire(import.meta.url);
const configure = require('../app.config.js');
const appJson = JSON.parse(readFileSync(new URL('../app.json', import.meta.url), 'utf8')).expo;
const facebookIn = (config) => config.plugins.find((plugin) => Array.isArray(plugin) && plugin[0] === 'react-native-fbsdk-next')[1];
const REAL = facebookIn(appJson);
const KEYS = ['EXPO_PUBLIC_API_URL', 'EXPO_PUBLIC_META_EVENTS', 'AIRBRIDGE_ENVIRONMENT', 'AIRBRIDGE_APP_TOKEN'];

function facebook(env) {
  const previous = KEYS.map((key) => [key, process.env[key]]);
  try {
    for (const key of KEYS) delete process.env[key];
    Object.assign(process.env, env);
    return facebookIn(configure({ config: structuredClone(appJson) }));
  } finally {
    for (const [key, value] of previous) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
  }
}

test('개발 빌드에는 실제 Facebook 번호·토큰·주소가 들어가지 않고, 플러그인이 꼭 받는 칸은 비지 않는다', () => {
  for (const env of [{}, { EXPO_PUBLIC_API_URL: 'https://dev.acttub.com' }, { EXPO_PUBLIC_META_EVENTS: '0' }]) {
    const used = facebook(env);
    for (const key of ['appID', 'clientToken', 'scheme']) {
      assert.notEqual(used[key], REAL[key], key);
      assert.ok(used[key], key);
    }
    assert.equal(used.isAutoInitEnabled, false);
    assert.equal(used.displayName, REAL.displayName);
  }
});

test('운영 빌드와 이벤트 도착을 확인하는 내부 빌드는 실제 번호를 쓴다', () => {
  assert.deepEqual(facebook({ EXPO_PUBLIC_API_URL: 'https://acttub.com', AIRBRIDGE_ENVIRONMENT: 'production', AIRBRIDGE_APP_TOKEN: 'test' }), REAL);
  assert.deepEqual(facebook({ EXPO_PUBLIC_META_EVENTS: '1' }), REAL);
});

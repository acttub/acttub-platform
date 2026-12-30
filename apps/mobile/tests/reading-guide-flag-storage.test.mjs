import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';

import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

const store = memoryStorage();
globalThis.guideStorage = store;
const device = 'export const deviceStorage = () => globalThis.guideStorage;';
stubModules({ '../device-storage.ts': device, './device-storage.ts': device });
const {
  AUTO_ADVANCE_TIP_KEY, hideAutoAdvanceTip, isAutoAdvanceTipHidden, hasSeenFirstReadingGuide, markFirstReadingGuideSeen,
} = await import('../lib/reading/guide-flag.ts');

beforeEach(() => store.values.clear());

test('기기 저장소에 숨김 표시가 없으면 자동 넘김 안내를 띄우고, 다시 보지 않기를 남기면 숨긴다', async () => {
  assert.equal(await isAutoAdvanceTipHidden(), false);
  await hideAutoAdvanceTip();
  assert.equal(store.values.get(AUTO_ADVANCE_TIP_KEY), '1');
  assert.equal(await isAutoAdvanceTipHidden(), true);
});

test('저장소를 못 읽으면 숨긴 것으로 보고, 못 쓰면 조용히 넘어간다', async (t) => {
  t.mock.method(store, 'getItem', async () => { throw new Error('locked'); });
  t.mock.method(store, 'setItem', async () => { throw new Error('full'); });
  assert.equal(await isAutoAdvanceTipHidden(), true);
  await hideAutoAdvanceTip();
  assert.equal(store.values.size, 0);
});

test('첫 리딩 안내는 기기에 한 번 본 것으로 남고, 못 읽으면 본 것으로 친다', async (t) => {
  assert.equal(await hasSeenFirstReadingGuide(), false);
  await markFirstReadingGuideSeen();
  assert.equal(await hasSeenFirstReadingGuide(), true);
  assert.equal(store.values.get('acttub.reading.firstGuideSeen'), '1');
  assert.equal(await isAutoAdvanceTipHidden(), false);
  t.mock.method(store, 'getItem', async () => { throw new Error('x'); });
  assert.equal(await hasSeenFirstReadingGuide(), true);
});

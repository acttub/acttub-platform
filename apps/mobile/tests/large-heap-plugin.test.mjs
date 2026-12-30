import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import test from 'node:test';

const require = createRequire(import.meta.url);

test('안드로이드 앱 메모리 한도를 넓힌다 — 응급처치(SOMA-699)', async () => {
  assert.ok(require('../app.json').expo.plugins.includes('./plugins/with-large-heap.js'));
  const { mods } = require('../plugins/with-large-heap.js')({ name: 'acttub', slug: 'acttub' });
  const manifest = { manifest: { application: [{ $: { 'android:name': '.MainApplication' } }] } };
  const { modResults } = await mods.android.manifest({ modResults: manifest, modRequest: {} });
  assert.equal(modResults.manifest.application[0].$['android:largeHeap'], 'true');
});

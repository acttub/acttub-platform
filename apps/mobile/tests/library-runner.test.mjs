import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';

import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

// 파일·저장소·압축·API 만 바꾸고 큐(upload-queue)와 검사(video-checks)는 그대로 돈다.
const state = {
  storage: memoryStorage(),
  files: new Map(),
  moveFails: false,
  copyFails: false,
  deleted: [],
  temporary: [],
  intents: [],
  meta: null,
  compress: async uri => ({ uri: 'file:///cache/small.mp4', originalBytes: 9_000, compressedBytes: 1_000, source: uri }),
  complete: async () => ({ id: 'video-1' }),
  getVideo: async () => ({ purged_at: null }),
  asked: [],
  events: [],
  user: { id: 'u1' },
};
globalThis.__libraryRunner = state;
globalThis.require = name => {
  assert.equal(name, 'react-native-compressor');
  if (!state.meta) throw new Error('native module missing');
  return { getVideoMetaData: async () => state.meta };
};

stubModules({
  '@react-native-async-storage/async-storage': 'export default globalThis.__libraryRunner.storage;',
  'expo-file-system': `const s = globalThis.__libraryRunner;
    export class File {
      constructor(dir, name) { const base = dir.uri ?? String(dir); this.uri = name === undefined ? base : base + '/' + name; }
      get name() { return this.uri.slice(this.uri.lastIndexOf('/') + 1); }
      get exists() { return s.files.has(this.uri); }
      get size() { return s.files.get(this.uri); }
      copySync(dest) { if (s.copyFails) throw new Error('copy failed'); s.files.set(dest.uri, s.files.get(this.uri)); }
      moveSync(dest) { if (s.moveFails) throw new Error('other volume'); s.files.set(dest.uri, s.files.get(this.uri)); s.files.delete(this.uri); }
    }
    export class Directory {
      constructor(dir, name) { const base = dir.uri ?? String(dir); this.uri = name === undefined ? base : base + '/' + name; }
      get exists() { return this.list().length > 0; }
      list() {
        return [...s.files.keys()].filter(uri => uri.startsWith(this.uri + '/') && !uri.slice(this.uri.length + 1).includes('/')).map(uri => new File(uri));
      }
    }
    export const Paths = { cache: new Directory('file:///cache') };`,
  '@/lib/account-files': `import { Directory } from 'expo-file-system';
    const s = globalThis.__libraryRunner;
    export const LIBRARY_DIRECTORY_NAME = 'archive';
    export const libraryDirectory = () => new Directory('file:///docs/archive');
    export const deleteDeviceFile = async uri => { s.deleted.push(uri); s.files.delete(uri); };
    export const trackTemporaryDeviceFile = async uri => { s.temporary.push(uri); };`,
  '@/lib/token-store': 'export const getStoredUser = () => globalThis.__libraryRunner.user;',
  '@/lib/compress': 'export const compressVideo = uri => globalThis.__libraryRunner.compress(uri);',
  '@/lib/analytics': 'export const logEvent = (name, params) => globalThis.__libraryRunner.events.push([name, params]);',
  '@/lib/api': `const s = globalThis.__libraryRunner;
    export const api = {
      createVideoIntent: async body => { s.intents.push(body); return { intent_id: 'intent-' + s.intents.length, upload_url: 'https://s3.test/put', expires_at: '2999-01-01T00:00:00Z' }; },
      startUploadToUrl: () => ({ result: Promise.resolve({ kind: 'uploaded' }) }),
      completeVideoIntent: (intentId, requestId, options) => s.complete(intentId, requestId, options),
      getVideo: async id => { s.asked.push(id); return s.getVideo(id); },
    };`,
});

const { ApiError, NetworkError } = await import('../lib/api-request.ts');
const runner = await import('../lib/library/library-runner.ts');

const ARCHIVE = /^file:\/\/\/docs\/archive\/lib-\d+-[a-z0-9]+\.mp4$/;
/** 앱을 다시 켰을 때처럼 기기에 남아 있던 업로드 대기 항목에서 시작한다. 그 계정으로 로그인해 있다. */
async function leftInQueue(entry) {
  state.user = { id: entry.owner };
  const raw = await state.storage.getItem('acttub.library.uploadQueue');
  const list = raw ? JSON.parse(raw) : [];
  list.push({ contentType: 'video/mp4', intentId: null, status: 'queued', lastError: null, ...entry });
  await state.storage.setItem('acttub.library.uploadQueue', JSON.stringify(list));
}
let changes = 0;
runner.onLibraryChange(() => { changes += 1; });

beforeEach(() => {
  state.storage.values.clear();
  state.files.clear();
  Object.assign(state, { moveFails: false, copyFails: false, deleted: [], temporary: [], intents: [], asked: [], meta: null, events: [], user: { id: 'u1' } });
  state.compress = async () => ({ uri: 'file:///cache/small.mp4', originalBytes: 9_000, compressedBytes: 1_000 });
  state.complete = async () => ({ id: 'video-1' });
  state.getVideo = async () => ({ purged_at: null });
  state.files.set('file:///cache/small.mp4', 1_000);
  changes = 0;
});

test('5분이 넘는 영상은 기기에 저장하지 않고 거른다', async () => {
  const outcome = await runner.saveRecordingToLibrary({ uri: 'file:///camera/long.mp4', durationMs: 300_001, owner: 'u1' });
  assert.deepEqual(outcome, { kind: 'rejected', code: 'video_too_long' });
  assert.deepEqual(await runner.pendingLibraryUploads('u1'), []);
});

test('찍은 영상을 보관함 폴더로 옮겨 큐에 넣고, 줄인 업로드본으로 올린 뒤 기기 사본 하나를 남긴다', async () => {
  state.files.set('file:///camera/a.mp4', 50_000);
  const completed = [];
  state.complete = async (...args) => { completed.push(args); return { id: 'video-1' }; };

  const outcome = await runner.saveRecordingToLibrary({ uri: 'file:///camera/a.mp4', durationMs: 12_000, owner: 'u1', faceMosaic: true });
  assert.equal(outcome.kind, 'queued');
  assert.match(outcome.entry.uri, ARCHIVE);
  assert.equal(outcome.entry.status, 'queued');
  assert.equal(state.files.has('file:///camera/a.mp4'), false, '원본을 두 벌 두지 않는다');
  assert.equal(runner.savedFileFor(outcome.entry.id), outcome.entry.uri);

  await runner.flushLibraryUploads('u1');

  assert.deepEqual(state.intents, [{
    request_id: outcome.entry.requestId,
    content_type: 'video/mp4',
    byte_size: 1_000,
    duration_ms: 12_000,
  }]);
  assert.deepEqual(completed, [['intent-1', outcome.entry.requestId, { faceMosaic: true }]]);
  assert.equal(await runner.confirmedVideoFor(outcome.entry.id), 'video-1');
  assert.equal(await runner.confirmedVideoFor('lib-1'), null);
  assert.deepEqual(state.temporary, ['file:///cache/small.mp4']);
  assert.deepEqual(state.deleted, ['file:///cache/small.mp4'], '줄인 업로드본만 지운다');
  assert.deepEqual(await runner.pendingLibraryUploads('u1'), []);
  assert.equal(await runner.localCopyFor('video-1'), outcome.entry.uri);
  assert.ok(changes > 0);
});

test('보관함 알림을 받는 중 구독을 풀면 뒤의 올리기 알림은 남은 화면만 받는다', async () => {
  const seen = [];
  const off = runner.onLibraryChange(() => {
    seen.push('한 번');
    off();
  });
  const offLast = runner.onLibraryChange(() => seen.push('계속'));
  try {
    state.files.set('file:///camera/change.mp4', 1_000);
    await runner.saveRecordingToLibrary({ uri: 'file:///camera/change.mp4', durationMs: 1_000, owner: 'u1' });
    await runner.flushLibraryUploads('u1');
    assert.deepEqual(seen.slice(0, 2), ['한 번', '계속']);
    assert.ok(seen.length > 2);
    assert.ok(seen.slice(2).every((value) => value === '계속'));
  } finally {
    off();
    offLast();
  }
});

test('다른 계정으로 로그인했거나 로그아웃한 동안에는 앞 계정의 영상을 올리지 않는다', async () => {
  for (const user of [{ id: 'u2' }, null]) {
    state.user = user;
    state.files.set('file:///camera/c.mp4', 10);
    await runner.saveRecordingToLibrary({ uri: 'file:///camera/c.mp4', durationMs: 1_000, owner: 'u1' });
    await runner.flushLibraryUploads('u1');
  }
  assert.deepEqual(state.intents, []);
  assert.equal((await runner.pendingLibraryUploads('u1')).length, 2);

  state.user = { id: 'u1' };
  await runner.flushLibraryUploads('u1');
  assert.deepEqual(await runner.pendingLibraryUploads('u1'), []);
});

test('얼굴 가리기를 골랐는지 모르는 옛 대기 항목은 고른 것으로 보낸다', async () => {
  const sent = [];
  state.complete = async (_intent, _request, options) => { sent.push(options.faceMosaic); return { id: 'video-1' }; };
  state.files.set('file:///docs/archive/lib-old.mp4', 10);
  await leftInQueue({ id: 'lib-old', owner: 'u1', requestId: 'r-old', uri: 'file:///docs/archive/lib-old.mp4', durationMs: 1_000, createdAt: Date.now() });
  await runner.flushLibraryUploads('u1');
  assert.deepEqual(sent, [true]);
});

test('빈 영상은 거르고, 옮길 수 없으면 복사하고, 그것도 안 되면 저장하지 못했다고 알린다', async () => {
  assert.deepEqual(await runner.saveRecordingToLibrary({ uri: 'file:///camera/none.mp4', durationMs: 1_000, owner: 'u1' }), { kind: 'rejected', code: 'video_empty' });

  state.moveFails = true;
  state.files.set('file:///camera/b.mp4', 10);
  const copied = await runner.saveRecordingToLibrary({ uri: 'file:///camera/b.mp4', durationMs: 1_000, owner: 'u1' });
  assert.match(copied.entry.uri, ARCHIVE);
  await runner.flushLibraryUploads('u1');

  state.copyFails = true;
  assert.deepEqual(await runner.saveRecordingToLibrary({ uri: 'file:///camera/b.mp4', durationMs: 1_000, owner: 'u1' }), { kind: 'rejected', code: 'save_failed' });
  assert.deepEqual(await runner.pendingLibraryUploads('u1'), []);
});

test('큐에 적지 못하면 저장하지 못했다고 알린다', async () => {
  state.files.set('file:///camera/c.mp4', 10);
  const { setItem } = state.storage;
  state.storage.setItem = async () => { throw new Error('disk full'); };
  try {
    assert.deepEqual(await runner.saveRecordingToLibrary({ uri: 'file:///camera/c.mp4', durationMs: 1_000, owner: 'u1' }), { kind: 'rejected', code: 'save_failed' });
  } finally {
    state.storage.setItem = setItem;
  }
});

test('사용자가 버린 대기 영상은 파일도 지운다', async () => {
  state.files.set('file:///camera/b.mp4', 10);
  state.complete = async () => { throw new TypeError('broken'); };
  state.user = { id: 'u2' };
  const { entry } = await runner.saveRecordingToLibrary({ uri: 'file:///camera/b.mp4', durationMs: 1_000, owner: 'u2' });
  await runner.flushLibraryUploads('u2');
  assert.deepEqual((await runner.pendingLibraryUploads('u2')).map((e) => [e.id, e.status]), [[entry.id, 'failed']]);
  await runner.removePendingUpload(entry.id);
  assert.deepEqual(await runner.pendingLibraryUploads('u2'), []);
  assert.equal(state.files.has(entry.uri), false);
});

test('앱을 업데이트해 앱 폴더의 주소가 바뀌어도 대기 영상과 사본을 찾는다', async () => {
  const id = `lib-${Date.now()}-abcde`;
  state.files.set(`file:///docs/archive/${id}.mp4`, 10);
  await leftInQueue({ id, owner: 'u1', requestId: 'r', uri: `file:///old-container/archive/${id}.mp4`, durationMs: 1_000, createdAt: Date.now() });
  const [entry] = await runner.pendingLibraryUploads('u1');
  assert.equal(entry.uri, `file:///docs/archive/${id}.mp4`);
  const compressed = [];
  state.compress = async (uri) => { compressed.push(uri); return { uri: 'file:///cache/small.mp4', compressedBytes: 1_000 }; };
  await runner.flushLibraryUploads('u1');
  assert.deepEqual(compressed, [`file:///docs/archive/${id}.mp4`]);
  assert.equal(await runner.localCopyFor('video-1'), `file:///docs/archive/${id}.mp4`);
});

test('앱으로 돌아오면 연결이 끊겨 멈춘 영상만 잇고, 다른 까닭의 실패는 두고 본다', async () => {
  await leftInQueue({ id: 'lib-1', owner: 'u8', requestId: 'r', uri: 'file:///docs/archive/lib-1.mp4', durationMs: 1_000, createdAt: Date.now(), status: 'failed', lastError: 'video_quota' });
  await runner.resumeLibraryUploads('u8');
  assert.equal(state.intents.length, 0);
  await leftInQueue({ id: 'lib-2', owner: 'u8', requestId: 'r2', uri: 'file:///docs/archive/lib-2.mp4', durationMs: 1_000, createdAt: Date.now(), lastError: 'NetworkError' });
  await runner.resumeLibraryUploads('u8');
  assert.deepEqual(await runner.pendingLibraryUploads('u8'), []);
});

test('길이를 모르면 기기에서 재고, 5분이 넘으면 올리지 않는다', async () => {
  state.meta = { duration: 301 };
  state.files.set('file:///camera/c.mp4', 10);
  await leftInQueue({ id: 'c', owner: 'u3', requestId: 'r-c', uri: 'file:///camera/c.mp4', durationMs: null, createdAt: Date.now() });

  await runner.flushLibraryUploads('u3');

  assert.equal(state.intents.length, 0);
  assert.deepEqual((await runner.pendingLibraryUploads('u3')).map((e) => [e.status, e.lastError]), [['failed', 'video_too_long']]);
  assert.ok(state.files.has('file:///camera/c.mp4'));
});

test('기기에서 잰 길이로 올리고, 길이를 끝내 모르면 1초로 보낸다', async () => {
  state.meta = { duration: 2.4 };
  await leftInQueue({ id: 'd', owner: 'u4', requestId: 'r-d', uri: 'file:///camera/d.mp4', durationMs: null, createdAt: Date.now() });
  await runner.flushLibraryUploads('u4');
  assert.equal(state.intents.at(-1).duration_ms, 2_400);

  state.meta = null;
  await leftInQueue({ id: 'e', owner: 'u4', requestId: 'r-e', uri: 'file:///camera/e.mp4', durationMs: null, createdAt: Date.now() });
  await runner.flushLibraryUploads('u4');
  assert.equal(state.intents.at(-1).duration_ms, 1_000);
});

test('압축이 실패해 원본이 한도를 넘으면 버리지 않고 실패로 남긴다', async () => {
  state.files.set('file:///camera/big.mp4', 200 * 1024 * 1024);
  state.compress = async uri => ({ uri, originalBytes: null, compressedBytes: null, fallback: 'timeout' });
  await leftInQueue({ id: 'big', owner: 'u5', requestId: 'r-big', uri: 'file:///camera/big.mp4', durationMs: 5_000, createdAt: Date.now() });

  await runner.flushLibraryUploads('u5');

  const [left] = await runner.pendingLibraryUploads('u5');
  assert.equal(left.status, 'failed');
  assert.equal(left.lastError, 'compress_failed');
  assert.deepEqual(state.temporary, []);
  // 몇 번 났는지 셀 길이 없었다(11/4 S23 리뷰) — 원본 크기·길이 구간과 함께 남긴다.
  assert.deepEqual(state.events, [['video_compress_fallback', { reason: 'timeout', outcome: 'blocked', size_mb: '200+', length: '0-30s' }]]);
});

test('압축이 실패해도 원본이 한도 안이면 원본으로 올리고 그 사실을 남긴다', async () => {
  state.files.set('file:///camera/mid.mp4', 60 * 1024 * 1024);
  state.compress = async uri => ({ uri, originalBytes: 60 * 1024 * 1024, compressedBytes: null, fallback: 'error' });
  await leftInQueue({ id: 'mid', owner: 'u5b', requestId: 'r-mid', uri: 'file:///camera/mid.mp4', durationMs: 150_000, createdAt: Date.now() });

  await runner.flushLibraryUploads('u5b');

  assert.deepEqual(await runner.pendingLibraryUploads('u5b'), []);
  assert.equal(state.intents.length, 1);
  assert.deepEqual(state.events, [['video_compress_fallback', { reason: 'error', outcome: 'original', size_mb: '50-100', length: '2-3m' }]]);
});

test('줄인 업로드본이 한도를 넘거나 비었으면 까닭과 함께 남긴다', async () => {
  for (const compressedBytes of [101 * 1024 * 1024, 0]) {
    state.storage.values.clear();
    state.compress = async () => ({ uri: 'file:///cache/out.mp4', originalBytes: null, compressedBytes });
    await leftInQueue({ id: 'huge', owner: 'u6', requestId: 'r', uri: 'file:///docs/archive/huge.mp4', durationMs: 5_000, createdAt: Date.now() });
    await runner.flushLibraryUploads('u6');
    assert.deepEqual((await runner.pendingLibraryUploads('u6')).map((e) => [e.status, e.lastError]), [['failed', 'video_too_large']]);
  }
  assert.equal(state.intents.length, 0);
});

test('기기 복사본은 파일이 사라졌으면 없다고 하고, 잊으면 파일도 지운다', async () => {
  state.storage.values.set('acttub.library.localCopies', JSON.stringify({ v1: 'file:///docs/archive/v1.mp4', v2: 'file:///docs/archive/v2.mp4' }));
  state.files.set('file:///docs/archive/v1.mp4', 10);

  assert.equal(await runner.localCopyFor('v1'), 'file:///docs/archive/v1.mp4');
  assert.equal(await runner.localCopyFor('v2'), null);
  assert.equal(await runner.localCopyFor('v3'), null);

  await runner.forgetLocalCopy('v1');
  assert.equal(await runner.localCopyFor('v1'), null);
  assert.deepEqual(state.deleted, ['file:///docs/archive/v1.mp4']);
  assert.deepEqual(JSON.parse(state.storage.values.get('acttub.library.localCopies')), { v2: 'file:///docs/archive/v2.mp4' });

  await runner.forgetLocalCopy('none');
  assert.deepEqual(state.deleted, ['file:///docs/archive/v1.mp4']);
});

test('기기 복사본 기록이 깨졌으면 비어 있는 것으로 본다', async () => {
  state.storage.values.set('acttub.library.localCopies', '[1,2]');
  assert.equal(await runner.localCopyFor('v1'), null);
  state.storage.values.set('acttub.library.localCopies', '{not json');
  assert.equal(await runner.localCopyFor('v1'), null);
});

const DAY = 86_400_000;

test('앱을 켤 때 14일이 지난 기기 사본과 캐시에 남은 옛 원본을 지우고, 아직 쓰는 파일은 둔다', async () => {
  const old = `file:///docs/archive/lib-${Date.now() - 14 * DAY - 1_000}-abcde.mp4`;
  const recent = `file:///docs/archive/lib-${Date.now() - 13 * DAY}-abcde.mp4`;
  const keep = ['file:///cache/ImagePicker/queued.mov', 'file:///cache/copied.mp4', 'file:///cache/photo.jpg', 'file:///cache/sub/other.mp4', recent];
  const gone = [old, 'file:///cache/small.mp4', 'file:///cache/Camera/a.mov', 'file:///cache/ImagePicker/b.MP4'];
  for (const uri of [...keep, ...gone]) state.files.set(uri, 10);
  await leftInQueue({ id: 'q', owner: 'someone', requestId: 'r', uri: 'file:///old-container/ImagePicker/queued.mov', durationMs: 1, createdAt: Date.now() });
  state.storage.values.set('acttub.library.localCopies', JSON.stringify({ v1: 'file:///cache/copied.mp4', v2: old }));

  await runner.sweepLibraryFiles();

  assert.deepEqual([...state.files.keys()].sort(), [...keep].sort());
  assert.equal(await runner.localCopyFor('v2'), null);
  assert.equal(await runner.confirmedVideoFor(old.slice(old.lastIndexOf('/') + 1, -4)), 'v2', '사본을 지운 뒤에도 어느 영상인지 안다');
});

test('목록을 못 읽으면 캐시의 원본을 지우지 않는다', async () => {
  state.files.set('file:///cache/Camera/a.mov', 10);
  const { getItem } = state.storage;
  state.storage.getItem = async () => { throw new Error('storage down'); };
  try {
    await assert.rejects(runner.sweepLibraryFiles(), /storage down/);
  } finally {
    state.storage.getItem = getItem;
  }
  assert.deepEqual(state.deleted, []);
});

test('서버가 지웠다고 답한 영상의 사본만 지우고, 답을 못 받으면 둔다. 한 시간에 한 번만 묻는다', async (t) => {
  t.mock.timers.enable({ apis: ['Date'], now: Date.now() + 10 * DAY });
  const answers = {
    alive: async () => ({ purged_at: null }),
    purged: async () => ({ purged_at: '2026-12-01T00:00:00Z' }),
    deleted: async () => { throw new ApiError(404, 'video_not_found', 'video_not_found', 'video_not_found'); },
    offline: async () => { throw new NetworkError(); },
    broken: async () => { throw new ApiError(500, 'boom'); },
    expired: async () => { throw new ApiError(401, 'unauthorized'); },
    proxy: async () => { throw new ApiError(404, 'Not Found'); },
  };
  state.getVideo = (id) => answers[id]();
  const copies = Object.fromEntries(Object.keys(answers).map((id) => [id, `file:///docs/archive/${id}.mp4`]));
  for (const uri of Object.values(copies)) state.files.set(uri, 10);
  state.storage.values.set('acttub.library.localCopies', JSON.stringify({ ...copies, swept: 'file:///docs/archive/swept.mp4' }));

  await runner.forgetRemovedVideos();
  assert.deepEqual([...state.deleted].sort(), [copies.deleted, copies.purged]);
  assert.equal(state.asked.includes('swept'), false, '사본이 없는 영상은 묻지 않는다');

  const asked = state.asked.length;
  await runner.forgetRemovedVideos();
  assert.equal(state.asked.length, asked);
  t.mock.timers.tick(60 * 60_000);
  await runner.forgetRemovedVideos();
  assert.equal(state.asked.length, asked + 5);
});

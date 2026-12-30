import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';

import { ApiError, NetworkError } from '../lib/api-request.ts';
import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

const DAY = 86_400_000;
const NOW = 10_000_000_000;
const storage = globalThis.recordingStorage = memoryStorage();
stubModules({
  '@react-native-async-storage/async-storage': 'export default globalThis.recordingStorage;',
  '@/lib/token-store': 'export const getStoredUser = () => globalThis.phone.user;',
  '@/lib/account-files': 'export const discardDeviceFiles = async (uris) => uris.forEach(globalThis.phone.discard);',
  'expo-file-system': 'export class File { constructor(uri) { this.uri = uri; } async bytes() { return this.uri; } }',
  '@/lib/api': 'export const api = { uploadReadingRecording: (id, body) => globalThis.phone.send(id, body) };',
});
const { RECORDING_QUEUE_KEY, RECORDING_QUEUE_TTL_MS, recordingQueue: q } = await import('../lib/reading/recording-queue.ts');
beforeEach((t) => { t.mock.method(Date, 'now', () => NOW); });

/** 녹음 파일이 있는 폰과 녹음 API 흉내. 서버는 request_id 로 멱등하고 같은 (회차, 줄)은 큰 attempt_no 가 대체한다. */
function phone({ failures = [] } = {}) {
  const items = storage.values;
  items.clear();
  const disk = new Set();
  const server = { rows: new Map(), byRequest: new Map(), posts: [] };
  let seq = 0;
  const device = {
    items, disk, server,
    discard: (uri) => disk.delete(uri),
    async send(sessionId, body) {
      const entries = JSON.parse(items.get(RECORDING_QUEUE_KEY));
      const { owner } = entries.find((e) => e.requestId === body.request_id);
      return device.upload({
        sessionId, owner, requestId: body.request_id, lineId: body.line_id, attemptNo: body.attempt_no,
        contentType: body.audio.type, uri: await body.audio.bytes(),
      });
    },
    upload: async (entry) => {
      server.posts.push(entry);
      const failure = failures.shift();
      if (failure === 'network') throw new NetworkError();
      if (failure === 503) throw new ApiError(503, 'audio_conversion_failed', 'audio_conversion_failed', 'audio_conversion_failed');
      if (failure === 404) throw new ApiError(404, 'session_not_found', 'session_not_found', 'session_not_found');
      if (failure === 422) throw new ApiError(422, 'recording_too_long', 'recording_too_long', 'recording_too_long');
      const existing = server.byRequest.get(entry.requestId);
      if (existing) return existing;
      const key = `${entry.sessionId}:${entry.lineId}`;
      const prev = server.rows.get(key);
      if (prev && prev.attempt_no >= entry.attemptNo) return prev; // 작은 번호는 무시하고 현재 값
      const row = { id: `rec_${++seq}`, line_id: entry.lineId, attempt_no: entry.attemptNo, content_type: entry.contentType };
      server.rows.set(key, row);
      server.byRequest.set(entry.requestId, row);
      return row;
    },
  };
  globalThis.phone = device;
  const entry = (n, overrides = {}) => {
    const uri = `file:///cache/line-${n}.m4a`;
    disk.add(uri);
    return {
      requestId: `rid-${n}`,
      sessionId: 'ses_1',
      lineId: `l${n}`,
      attemptNo: 1,
      uri,
      contentType: 'audio/mp4',
      durationMs: 3_000,
      transcript: null,
      transcriptSource: 'none',
      createdAt: NOW,
      ...overrides,
    };
  };
  device.entry = entry;
  return device;
}

test('reading.recording: 내 대사 둘을 말하면 줄마다 하나씩 올라가고(각 행의 line_id) 파일은 지워지며 큐가 빈다', async () => {
  const p = phone();
  await q.enqueue(p.entry(1));
  await q.enqueue(p.entry(2));
  const result = await q.flush();
  assert.deepEqual(result, { sent: 2, dropped: 0, failed: 0 });
  assert.deepEqual([...p.server.rows.values()].map((r) => r.line_id), ['l1', 'l2']);
  assert.equal(p.disk.size, 0);
  assert.deepEqual(await q.pending(), []);
  assert.equal(p.items.has(RECORDING_QUEUE_KEY), false);
});

test('reading.recording: 같은 줄을 "다시"로 다시 말하면(attempt_no 2) 행은 하나이고 뒤 것이 남는다', async () => {
  const p = phone();
  await q.enqueue(p.entry(1));
  await q.enqueue(p.entry(3, { lineId: 'l1', attemptNo: 2 }));
  await q.flush();
  assert.equal(p.server.rows.size, 1);
  assert.equal(p.server.rows.get('ses_1:l1').attempt_no, 2);
});

test('reading.recording: 변환 실패(503)는 같은 요청 id로 다시 시도하고 결국 행 하나·객체 하나다', async () => {
  const p = phone({ failures: [503] });
  await q.enqueue(p.entry(1));
  const first = await q.flush();
  assert.deepEqual(first, { sent: 0, dropped: 0, failed: 1 });
  assert.equal((await q.pending()).length, 1, '파일과 요청 id를 들고 있다');
  const second = await q.flush();
  assert.deepEqual(second, { sent: 1, dropped: 0, failed: 0 });
  assert.equal(p.server.posts[0].requestId, p.server.posts[1].requestId);
  assert.equal(p.server.rows.size, 1);
});

test('reading.recording: 오프라인이면 큐가 남고 앱을 다시 열어도(새 큐 인스턴스) 이어서 올린다', async () => {
  const p = phone({ failures: ['network'] });
  await q.enqueue(p.entry(1));
  await q.flush();
  assert.ok(p.items.get(RECORDING_QUEUE_KEY)?.includes('rid-1'), '저장소에 남는다');
  const { recordingQueue: restarted } = await import('../lib/reading/recording-queue.ts?reopened');
  assert.notEqual(q, restarted);
  const result = await restarted.flush();
  assert.deepEqual(result, { sent: 1, dropped: 0, failed: 0 });
});

test('reading.recording: 응답만 유실된 올리기를 재시도해도 같은 녹음 하나다', async () => {
  const p = phone();
  const e = p.entry(1);
  await q.enqueue(e);
  await q.flush();
  await q.enqueue({ ...e });
  await q.flush();
  assert.equal(p.server.rows.size, 1);
  assert.equal(p.server.posts.length, 2);
});

test('reading.recording: 대본·회차가 지워진 뒤 늦게 온 올리기(404)와 한도 422는 버리고 다시 보내지 않는다', async () => {
  const p = phone({ failures: [404, 422] });
  await q.enqueue(p.entry(1));
  await q.enqueue(p.entry(2));
  const result = await q.flush();
  assert.deepEqual(result, { sent: 0, dropped: 2, failed: 0 });
  assert.deepEqual(await q.pending(), []);
  assert.equal(p.disk.size, 0, '버린 파일도 지운다');
});

test('reading.recording: 7일 지난 파일은 올리지 않고 버린다', async () => {
  const p = phone();
  await q.enqueue(p.entry(1, { createdAt: NOW - RECORDING_QUEUE_TTL_MS - 1 }));
  await q.enqueue(p.entry(2, { createdAt: NOW - DAY }));
  const result = await q.flush();
  assert.deepEqual(result, { sent: 1, dropped: 1, failed: 0 });
  assert.equal(p.server.posts.length, 1);
  assert.equal(p.server.posts[0].lineId, 'l2');
});

test('reading.recording: 큐는 한 번에 하나씩만 돌아 겹쳐 불러도 같은 항목을 두 번 보내지 않는다', async () => {
  const p = phone();
  await q.enqueue(p.entry(1));
  const [a, b] = await Promise.all([q.flush(), q.flush()]);
  assert.deepEqual(a, b, '도는 중에 부르면 같은 결과를 함께 기다린다');
  assert.equal(a.sent, 1);
  assert.equal(p.server.posts.length, 1, '같은 항목을 두 번 보내지 않는다');
});

test('reading.recording: 올리는 중에 넣은 녹음이 사라지지 않고, 이어서 함께 올라간다', async () => {
  const p = phone();
  await q.enqueue(p.entry(1));
  const upload = p.upload;
  p.upload = async (entry) => {
    if (entry.lineId === 'l1') await q.enqueue(p.entry(2));
    return upload(entry);
  };
  assert.deepEqual(await q.flush(), { sent: 2, dropped: 0, failed: 0 });
  assert.deepEqual(p.server.posts.map((e) => e.lineId), ['l1', 'l2']);
  assert.deepEqual(await q.pending(), []);
});

test('reading.recording: 맨 앞 녹음 하나가 계속 실패해도 뒤의 녹음은 올라간다', async () => {
  for (const [status, code] of [[500, 'internal'], [413, 'payload_too_large'], [503, 'audio_conversion_failed']]) {
    const p = phone();
    await q.enqueue(p.entry(1));
    await q.enqueue(p.entry(2));
    const upload = p.upload;
    p.upload = async (entry) => {
      if (entry.lineId === 'l1') throw new ApiError(status, code, code, code);
      return upload(entry);
    };
    assert.deepEqual(await q.flush(), { sent: 1, dropped: 0, failed: 1 }, `${status}`);
    assert.deepEqual((await q.pending()).map((e) => e.lineId), ['l1']);
  }
});

test('reading.recording: 끊기거나 로그인이 만료됐으면 뒤의 녹음까지 헛되이 보내지 않는다', async () => {
  for (const error of [new NetworkError(), new ApiError(401, 'expired'), new ApiError(429, 'slow down'), new ApiError(503, 'down')]) {
    const p = phone();
    let calls = 0;
    p.upload = async () => { calls += 1; throw error; };
    await q.enqueue(p.entry(1));
    await q.enqueue(p.entry(2));
    assert.deepEqual(await q.flush(), { sent: 0, dropped: 0, failed: 2 });
    assert.equal(calls, 1);
  }
});

test('reading.recording: 다른 계정의 녹음은 올리지도 세지도 않고 두었다가, 그 사람이 다시 로그인하면 올린다', async () => {
  const p = phone();
  p.user = { id: 'a' };
  await q.enqueue(p.entry(1));
  p.user = { id: 'b' };
  await q.enqueue(p.entry(2));
  assert.deepEqual((await q.pending()).map((e) => e.lineId), ['l2']);
  assert.deepEqual(await q.flush(), { sent: 1, dropped: 0, failed: 0 });
  assert.deepEqual([...p.disk], ['file:///cache/line-1.m4a']);

  p.user = { id: 'a' };
  assert.deepEqual(await q.flush(), { sent: 1, dropped: 0, failed: 0 });
  assert.deepEqual(p.server.posts.map((e) => [e.lineId, e.owner]), [['l2', 'b'], ['l1', 'a']]);
});

test('녹음 큐: 7일이 막 지난 녹음만 지우고, 딱 7일 된 것은 올린다', async () => {
  const queue = q;
  const p = phone();
  const deleted = [];
  const sent = [];
  p.upload = async (e) => void sent.push(e.uri);
  p.discard = (uri) => void deleted.push(uri);
  const entry = (uri, createdAt) => ({ requestId: uri, sessionId: 's', lineId: uri, attemptNo: 1, uri, contentType: 'audio/m4a', durationMs: 1, transcript: null, transcriptSource: 'none', createdAt });
  await queue.enqueue(entry('stale', NOW - RECORDING_QUEUE_TTL_MS - 1));
  await queue.enqueue(entry('edge', NOW - RECORDING_QUEUE_TTL_MS));
  assert.deepEqual(await queue.flush(), { sent: 1, dropped: 1, failed: 0 });
  assert.deepEqual(sent, ['edge']);
  // 버린 녹음과 올린 녹음의 기기 파일이 지워진다.
  assert.deepEqual(deleted, ['stale', 'edge']);
});

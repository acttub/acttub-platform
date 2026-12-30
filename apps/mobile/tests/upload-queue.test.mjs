import assert from 'node:assert/strict';
import test from 'node:test';

import { ApiError, NetworkError, RequestAbortError } from '../lib/api-request.ts';
import { LIBRARY_QUEUE_KEY, LIBRARY_QUEUE_TTL_MS, canRetryUpload, createUploadQueue } from '../lib/library/upload-queue.ts';
import { memoryStorage } from './helpers/stub-modules.mjs';

const MINUTE = 60_000;
const INTENT_TTL = 30 * MINUTE;
const refuse = (status, code) => new ApiError(status, code, code, code, { detail: code });

/** 영상 API 흉내. 같은 요청 id 면 같은 자리를 주고, 본문이 다르면 거절하고, 파일이 없거나 30분이 지난 자리는 끝내 주지 않는다. */
function fakeServer(clock) {
  const intents = new Map();
  const videos = new Map();
  return {
    intents,
    videos,
    intent(entry, prepared) {
      const known = [...intents.values()].find((i) => i.requestId === entry.requestId);
      if (known && known.byteSize !== prepared.byteSize) throw refuse(422, 'request_fingerprint_mismatch');
      const intent = known ?? { id: `int_${intents.size + 1}`, requestId: entry.requestId, byteSize: prepared.byteSize, expiresAt: clock.now + INTENT_TTL, stored: false, videoId: null };
      intents.set(intent.id, intent);
      return { intent_id: intent.id, upload_url: `https://s3/${intent.id}`, expires_at: new Date(intent.expiresAt).toISOString() };
    },
    store(url) {
      intents.get(url.split('/').pop()).stored = true;
    },
    complete(intentId) {
      const intent = intents.get(intentId);
      if (!intent) throw refuse(404, 'upload_intent_not_found');
      if (!intent.videoId) {
        if (intent.expiresAt <= clock.now) throw refuse(422, 'upload_expired');
        if (!intent.stored) throw refuse(422, 'video_not_ready');
        intent.videoId = `vid_${intentId}`;
        videos.set(intent.videoId, intent);
      }
      return { id: intent.videoId };
    },
  };
}

/** 촬영본이 든 폰. fail 에 단계 이름을 적으면 그 단계가 한 번씩 그 오류로 끝난다(putAfter·completeAfter 는 서버에 닿은 뒤). */
function phone(fail = {}) {
  const clock = { now: 1_800_000_000_000 };
  const server = fakeServer(clock);
  const storage = memoryStorage();
  const disk = new Set();
  const confirmed = {};
  const cleaned = [];
  let ids = 0;
  let byteSize = 5_000_000;
  let signedIn = 'u1';
  const trip = (step) => {
    const error = fail[step]?.shift();
    if (error) throw error;
  };
  const deps = {
    storage,
    now: () => clock.now,
    newRequestId: () => `new-${++ids}`,
    isSignedIn: (owner) => owner === signedIn,
    prepare: async (entry) => {
      trip('prepare');
      return { uri: `${entry.uri}.small`, byteSize, contentType: entry.contentType };
    },
    intent: async (entry, prepared) => {
      trip('intent');
      return server.intent(entry, prepared);
    },
    put: async (url) => {
      if (fail.cancel?.shift()) return 'cancelled';
      trip('put');
      server.store(url);
      trip('putAfter');
      return 'uploaded';
    },
    complete: async (_entry, intentId) => {
      trip('complete');
      const video = server.complete(intentId);
      trip('completeAfter');
      return video;
    },
    cleanup: async (prepared) => void cleaned.push(prepared.uri),
    deleteFile: async (uri) => void disk.delete(uri),
    onUploaded: async (entry, video) => {
      trip('onUploaded');
      confirmed[entry.id] = video.id;
    },
  };
  const entry = (n, extra = {}) => {
    const uri = `file:///docs/archive/lib-${n}.mp4`;
    disk.add(uri);
    return { id: `lib-${n}`, owner: 'u1', requestId: `rid-${n}`, uri, contentType: 'video/mp4', durationMs: 3_000, createdAt: clock.now, ...extra };
  };
  return {
    clock, server, storage, disk, confirmed, cleaned, entry, deps,
    resize: (size) => { byteSize = size; },
    signIn: (owner) => { signedIn = owner; },
    /** 앱을 새로 켠 것과 같다 — 기억은 없고 저장소만 남는다. */
    queue: () => createUploadQueue(deps),
  };
}

const states = async (q, owner = 'u1') => (await q.pending(owner)).map((e) => [e.id, e.status, e.lastError]);

test('자리 받기 · 올리기 · 마무리를 지나면 영상이 하나 생기고 줄이 빈다. 기기 파일은 남고 줄인 파일만 지운다', async () => {
  const p = phone();
  const q = p.queue();
  await q.enqueue(p.entry(1));
  assert.deepEqual(await states(q), [['lib-1', 'queued', null]]);
  await q.flush('u1');
  assert.deepEqual(await states(q), []);
  assert.deepEqual(p.confirmed, { 'lib-1': 'vid_int_1' });
  assert.ok(p.disk.has('file:///docs/archive/lib-1.mp4'));
  assert.deepEqual(p.cleaned, ['file:///docs/archive/lib-1.mp4.small']);
  assert.equal(p.storage.values.has(LIBRARY_QUEUE_KEY), false);
});

// 어디에서 끊겨도, 얼마 뒤에 이어도 영상은 하나이고 파일은 남는다.
for (const step of ['intent', 'put', 'putAfter', 'complete', 'completeAfter']) {
  for (const minutes of [1, 35]) {
    test(`${step} 에서 연결이 끊기고 ${minutes}분 뒤에 앱을 다시 켜면 이어 올린다`, async () => {
      const p = phone({ [step]: [new NetworkError()] });
      await p.queue().enqueue(p.entry(1));
      await p.queue().flush('u1');
      assert.deepEqual(await states(p.queue()), [['lib-1', 'queued', 'NetworkError']]);
      assert.ok(p.disk.has('file:///docs/archive/lib-1.mp4'));

      p.clock.now += minutes * MINUTE;
      await p.queue().flush('u1');
      assert.deepEqual(await states(p.queue()), []);
      assert.equal(p.server.videos.size, 1);
      assert.ok(p.server.videos.has(p.confirmed['lib-1']));
    });
  }
}

test('서버의 영상 확인이 밀리면 까닭을 적어 두고, 다음 차례에 올린 영상 그대로 마무리한다', async () => {
  const p = phone({ complete: [refuse(503, 'video_check_busy')] });
  const steps = [];
  for (const step of ['intent', 'put', 'complete']) {
    const run = p.deps[step];
    p.deps[step] = (...args) => {
      steps.push(step);
      return run(...args);
    };
  }
  const q = p.queue();
  await q.enqueue(p.entry(1));
  await q.enqueue(p.entry(2));
  await q.flush('u1');
  assert.deepEqual(await states(q), [['lib-1', 'queued', 'video_check_busy'], ['lib-2', 'queued', null]]);
  assert.equal(canRetryUpload('video_check_busy'), true);
  assert.deepEqual(steps.splice(0), ['intent', 'put', 'complete']);

  await q.flush('u1');
  assert.deepEqual(await states(q), []);
  assert.deepEqual(steps, ['complete', 'intent', 'put', 'complete'], '밀렸던 영상은 다시 올리지 않는다');
  assert.deepEqual(p.confirmed, { 'lib-1': 'vid_int_1', 'lib-2': 'vid_int_2' });
});

test('다시 줄인 파일의 크기가 달라 서버가 같은 요청으로 보지 않으면 새 요청으로 올린다', async () => {
  const p = phone();
  // 자리는 받았지만 답을 못 받았다.
  const { intent } = p.deps;
  let lost = true;
  p.deps.intent = async (...args) => {
    const response = await intent(...args);
    if (lost) { lost = false; throw new RequestAbortError('timeout'); }
    return response;
  };
  await p.queue().enqueue(p.entry(1));
  await p.queue().flush('u1');
  p.resize(4_900_000);
  await p.queue().flush('u1');
  assert.deepEqual(await states(p.queue()), []);
  assert.equal(p.server.videos.size, 1);
  assert.equal([...p.server.videos.values()][0].requestId, 'new-1');
});

test('확정된 영상 id 를 적지 못하면 줄에 남아 다음에 같은 영상으로 다시 마무리한다', async () => {
  const p = phone({ onUploaded: [new Error('disk full')] });
  await p.queue().enqueue(p.entry(1));
  await p.queue().flush('u1');
  assert.deepEqual(await states(p.queue()), [['lib-1', 'failed', 'Error']]);
  await p.queue().flush('u1');
  assert.deepEqual(await states(p.queue()), []);
  assert.equal(p.server.videos.size, 1);
});

test('어떤 거절도 영상 파일을 지우지 않고 까닭과 함께 남긴다', async () => {
  const refusals = [
    [refuse(403, 'consent_required'), 'ApiError', true],
    [refuse(422, 'video_quota'), 'video_quota', true],
    [refuse(422, 'video_too_large'), 'video_too_large', false],
    [refuse(422, 'video_too_long'), 'video_too_long', false],
    [Object.assign(new Error('timeout'), { name: 'compress_failed' }), 'compress_failed', true],
    [new Error('codec'), 'Error', true],
    ['socket closed', 'error', true],
  ];
  for (const [error, code, again] of refusals) {
    const p = phone({ prepare: [error] });
    const q = p.queue();
    await q.enqueue(p.entry(1));
    await q.enqueue(p.entry(2));
    await q.flush('u1');
    assert.deepEqual(await states(q), [['lib-1', 'failed', code]], '다음 영상은 올라간다');
    assert.ok(p.disk.has('file:///docs/archive/lib-1.mp4'), code);
    assert.equal(canRetryUpload(code), again);

    await q.flush('u1');
    assert.deepEqual(await states(q), again ? [] : [['lib-1', 'failed', code]], '답이 같을 것은 다시 묻지 않는다');
  }
});

test('자리가 두 번 연달아 안 되면 그 까닭으로 남긴다', async () => {
  const p = phone({ complete: [refuse(422, 'upload_expired'), refuse(422, 'upload_expired')] });
  await p.queue().enqueue(p.entry(1));
  await p.queue().flush('u1');
  assert.deepEqual(await states(p.queue()), [['lib-1', 'failed', 'upload_expired']]);
});

test('연결이 끊기면(시간 초과·5xx·취소) 뒤의 영상은 다음으로 미룬다', async () => {
  for (const [fail, reason] of [
    [{ intent: [new RequestAbortError('timeout')] }, 'RequestAbortError'],
    [{ intent: [new ApiError(503, 'unavailable')] }, 'ApiError'],
    [{ cancel: [true] }, null],
  ]) {
    const p = phone(fail);
    const q = p.queue();
    await q.enqueue(p.entry(1));
    await q.enqueue(p.entry(2));
    await q.flush('u1');
    assert.deepEqual(await states(q), [['lib-1', 'queued', reason], ['lib-2', 'queued', null]]);
    await q.flush('u1');
    assert.deepEqual(await states(q), []);
    assert.equal(p.server.videos.size, 2);
  }
});

test('7일 동안 못 올린 영상은 파일을 지우고, 알릴 수 있게 항목은 남긴다. 다른 계정 것은 두고 다시 올리지도 않는다', async () => {
  const p = phone();
  const q = p.queue();
  const old = p.clock.now - LIBRARY_QUEUE_TTL_MS - 1;
  await q.enqueue(p.entry(1, { createdAt: old }));
  await q.enqueue(p.entry(2, { createdAt: old, owner: 'u2' }));
  await q.enqueue(p.entry(3, { createdAt: p.clock.now - LIBRARY_QUEUE_TTL_MS }));
  await q.flush('u1');
  await q.flush('u1');
  assert.deepEqual(await states(q), [['lib-1', 'failed', 'expired']]);
  assert.deepEqual(await states(q, 'u2'), [['lib-2', 'queued', null]]);
  assert.deepEqual([...p.disk], ['file:///docs/archive/lib-2.mp4', 'file:///docs/archive/lib-3.mp4']);
  assert.deepEqual(Object.keys(p.confirmed), ['lib-3']);

  await q.remove('lib-1');
  assert.deepEqual(await states(q), []);
});

test('사용자가 버리면 줄에서 빼고 파일도 지운다. 줄에 없는 것을 버려도 다른 파일은 그대로다', async () => {
  const p = phone();
  const q = p.queue();
  await q.enqueue(p.entry(1));
  await q.remove('lib-9');
  assert.equal(p.disk.size, 1);
  await q.remove('lib-1');
  assert.deepEqual(await states(q), []);
  assert.equal(p.disk.size, 0);
});

test('겹쳐 넣고 지워도 서로를 덮지 않는다', async () => {
  const p = phone();
  const q = p.queue();
  await q.enqueue(p.entry(0));
  await Promise.all([q.enqueue(p.entry(1)), q.remove('lib-0'), q.enqueue(p.entry(2)), q.enqueue(p.entry(3, { owner: 'u2' }))]);
  assert.deepEqual((await q.pending()).map((e) => e.id), ['lib-1', 'lib-2', 'lib-3']);
});

test('올리는 중에 들어온 새 영상도 이어서 올린다', async () => {
  const p = phone();
  let release;
  const gate = new Promise((r) => (release = r));
  const { put } = p.deps;
  let puts = 0;
  p.deps.put = async (...args) => {
    puts += 1;
    if (puts === 1) await gate;
    return put(...args);
  };
  const q = p.queue();
  await q.enqueue(p.entry(1));
  const running = q.flush('u1');
  await new Promise((r) => setTimeout(r, 0));
  await q.enqueue(p.entry(2));
  const second = q.flush('u1');
  release();
  await Promise.all([running, second]);
  assert.deepEqual(await states(q), []);
  assert.equal(puts, 2);
});

test('저장된 줄이 깨졌으면 빈 줄로 보고, 저장소를 못 읽으면 빈 줄이라고 하지 않고 던진다', async () => {
  const p = phone();
  for (const broken of ['{broken', JSON.stringify({ id: 'lib-1' })]) {
    p.storage.values.set(LIBRARY_QUEUE_KEY, broken);
    assert.deepEqual(await p.queue().pending('u1'), []);
  }
  p.storage.getItem = async () => { throw new Error('storage down'); };
  await assert.rejects(p.queue().pending('u1'), /storage down/);
});

// 영상은 넣은 계정의 보관함에만 들어간다.
for (const step of ['prepare', 'intent', 'put']) {
  test(`${step} 이 도는 사이 계정이 바뀌면 서버를 더 부르지 않고 멈추고, 그 계정으로 돌아오면 이어 올린다`, async () => {
    const p = phone();
    const calls = [];
    for (const name of ['prepare', 'intent', 'put', 'complete']) {
      const real = p.deps[name];
      p.deps[name] = async (...args) => {
        calls.push(name);
        const answer = await real(...args);
        if (name === step && calls.length <= 3) p.signIn('u2');
        return answer;
      };
    }
    const q = p.queue();
    await q.enqueue(p.entry(1));
    await q.enqueue(p.entry(2));
    await q.flush('u1');

    assert.equal(calls.at(-1), step, '바뀐 뒤에는 아무것도 부르지 않는다');
    assert.equal(p.server.videos.size, 0);
    assert.deepEqual((await states(q)).map(([id, status]) => [id, status]), [['lib-1', 'queued'], ['lib-2', 'queued']]);
    assert.ok(p.disk.has('file:///docs/archive/lib-1.mp4'));

    calls.push('돌아옴', '돌아옴', '돌아옴');
    p.signIn('u1');
    await q.flush('u1');
    assert.deepEqual(await states(q), []);
    assert.equal(p.server.videos.size, 2);
  });
}

test('마무리를 부르는 사이 계정이 바뀌어 거절되면 실패로 적지 않고 줄에 남긴다', async () => {
  const p = phone();
  const complete = p.deps.complete;
  p.deps.complete = async () => {
    p.signIn('u2');
    throw refuse(401, 'session_changed');
  };
  const q = p.queue();
  await q.enqueue(p.entry(1));
  await q.flush('u1');
  assert.equal((await states(q))[0][1], 'queued');

  p.deps.complete = complete;
  p.signIn('u1');
  await q.flush('u1');
  assert.deepEqual(await states(q), []);
});

import assert from 'node:assert/strict';
import test, { afterEach, mock } from 'node:test';

import { ApiError, NetworkError } from '../lib/api-request.ts';
import { stubModules } from './helpers/stub-modules.mjs';

const api = {};
globalThis.importApi = api;
stubModules({ '@/lib/api': 'export const api = globalThis.importApi;' });
afterEach(() => mock.restoreAll());
const {
  importAlert,
  importBody,
  retryFlags,
  runImport,
  runScriptImport,
  uploadScriptFile,
} = await import('../lib/reading/script-import.ts');

const TEXT = { kind: 'text', text: '윤서: 여기 있을 줄 알았어.\n태오: 어떻게 알았어.', source: 'paste' };
const NETWORK = '네트워크 연결을 확인하고 다시 시도해 주세요.';

const apiError = (status, code) => new ApiError(status, `raw ${code}`, code, code, { detail: code });

/** 나누기 서버 흉내. 시계는 기다린 시간만큼 간다. jobs 는 물을 때마다 하나씩 꺼내고 마지막 것은 계속 돌려준다. */
function fakeServer({ ticket = { import_id: 'imp-1', duplicate_script_id: null }, startError = null, jobs = [] } = {}) {
  const state = { now: 0, bodies: [], polls: 0, sleeps: [] };
  mock.restoreAll();
  mock.method(Date, 'now', () => state.now);
  mock.method(globalThis, 'setTimeout', (resolve, ms) => {
    state.sleeps.push(ms);
    state.now += ms;
    state.onWait?.();
    resolve();
  });
  Object.assign(api, {
    importScript: async (body) => {
      state.bodies.push(body);
      if (startError) throw startError;
      return ticket;
    },
    getScriptImport: async (id) => {
      assert.equal(id, 'imp-1');
      const next = jobs[Math.min(state.polls, jobs.length - 1)];
      state.polls += 1;
      if (next instanceof Error) throw next;
      return { id, script_id: null, failure: null, ...next };
    },
  });
  return state;
}

const RUNNING = { status: 'running' };

test('reading.script: 서버가 접수 요청 안에서 나눴으면 묻지 않고 그 결과로 끝낸다', async () => {
  const answer = async (over) => {
    const state = fakeServer({ ticket: { import_id: 'imp-1', duplicate_script_id: null, script_id: null, failure: null, ...over } });
    const result = await runImport(importBody(TEXT, {}, 'r'));
    assert.equal(state.polls, 0);
    return result;
  };
  assert.deepEqual(await answer({ status: 'succeeded', script_id: 'sc-1' }), { kind: 'saved', scriptId: 'sc-1' });
  assert.deepEqual(await answer({ status: 'failed', failure: 'not_script' }), { kind: 'not_script' });
  assert.deepEqual(await answer({ status: 'failed', failure: null }), { kind: 'error', message: NETWORK });
});

test('reading.script: 같은 요청을 아직 나누는 중이라는 답이면 끝날 때까지 묻는다', async () => {
  const state = fakeServer({
    ticket: { import_id: 'imp-1', duplicate_script_id: null, status: 'running', script_id: null, failure: null },
    jobs: [RUNNING, { status: 'succeeded', script_id: 'sc-1' }],
  });
  assert.deepEqual(await runImport(importBody(TEXT, {}, 'r')), { kind: 'saved', scriptId: 'sc-1' });
  assert.equal(state.polls, 2);
});

test('reading.script: 접수 답에 끝난 상태가 없으면(옛 서버) 바로 한 번, 그다음부터 1초마다 물어 저장된 대본 id로 끝난다', async () => {
  const state = fakeServer({
    jobs: [
      { status: 'pending' },
      RUNNING,
      { status: 'succeeded', script_id: 'sc-9' },
    ],
  });

  const result = await runImport(importBody(TEXT, {}, 'rid-1'));

  assert.deepEqual(result, { kind: 'saved', scriptId: 'sc-9' });
  assert.deepEqual(state.bodies, [
    { request_id: 'rid-1', allow_duplicate: false, skip_script_check: false, source: 'paste', raw_text: TEXT.text },
  ]);
  assert.deepEqual(state.sleeps, [1000, 1000]);
});

test('reading.script: 첫 물음에 끝난 작업은 기다리지 않는다', async () => {
  const state = fakeServer({
    jobs: [{ status: 'succeeded', script_id: 'sc-sample' }],
  });
  const sample = { kind: 'text', text: '옥상, 밤', source: 'sample' };

  assert.deepEqual(await runImport(importBody(sample, {}, 'rid-s')), { kind: 'saved', scriptId: 'sc-sample' });
  assert.equal(state.bodies[0].source, 'sample');
  assert.deepEqual(state.sleeps, []);
});

test('reading.script(R2.12): 120초가 지나도 끝나지 않으면 공용 오류로 멈춘다(물음 121번)', async () => {
  const state = fakeServer({ jobs: [RUNNING] });

  const result = await runImport(importBody(TEXT, {}, 'rid-1'));

  assert.deepEqual(result, { kind: 'error', message: NETWORK });
  assert.equal(state.now, 120_000);
  assert.equal(state.polls, 121);
  assert.deepEqual(importAlert(result), { title: '대본을 넣지 못했어요', message: NETWORK });
});

test('reading.script: 묻다가 연결이 끊겨도 계속 묻고, 없는 작업(404)이면 멈춘다', async () => {
  const done = { status: 'succeeded', script_id: 'sc-1' };
  const flaky = fakeServer({ jobs: [new NetworkError(), apiError(503, 'unknown_error'), done] });
  assert.deepEqual(await runImport(importBody(TEXT, {}, 'r')), { kind: 'saved', scriptId: 'sc-1' });
  assert.equal(flaky.polls, 3);

  const gone = fakeServer({ jobs: [apiError(404, 'import_not_found')] });
  assert.deepEqual(await runImport(importBody(TEXT, {}, 'r')), { kind: 'error', message: NETWORK });
  assert.equal(gone.polls, 1);
});

test('reading.script: 작업 실패 종류마다 팝업이 갈린다 — 대본 아님 R2.8, 배역 0명 R2.13, 너무 김·100개 R2.12, 그 밖 공용 오류', async () => {
  const outcome = async (failure) => {
    fakeServer({ jobs: [{ status: 'failed', failure }] });
    const stop = await runImport(importBody(TEXT, {}, 'r'));
    return [stop.kind, importAlert(stop)];
  };
  assert.deepEqual(await outcome('not_script'), ['not_script', null]);
  assert.deepEqual(await outcome('no_characters'), [
    'no_characters',
    { title: '배역을 찾지 못했어요', message: '대본에 말하는 사람 이름이 있는지 확인하고 다시 넣어 주세요.' },
  ]);
  assert.deepEqual(await outcome('script_too_long'), [
    'too_long',
    { title: '대본이 너무 길어요', message: '원문 100,000자까지 저장할 수 있어요.' },
  ]);
  assert.deepEqual(await outcome('script_limit'), [
    'script_limit',
    { title: '대본을 더 넣을 수 없어요', message: '대본은 100개까지 둘 수 있어요. 안 쓰는 대본을 지우면 다시 넣을 수 있어요.' },
  ]);
  assert.deepEqual(await outcome('failed'), ['error', { title: '대본을 넣지 못했어요', message: NETWORK }]);
});

test('reading.script(R2.7·R2.8): 같은 글이면 그 대본 id로 멈추고, 다시 보낼 때는 새 요청 id에 플래그를 단다', async () => {
  const dup = fakeServer({ ticket: { import_id: null, duplicate_script_id: 'sc-old' } });
  const stop = await runImport(importBody(TEXT, {}, 'rid-1'));
  assert.deepEqual(stop, { kind: 'duplicate', scriptId: 'sc-old' });
  assert.equal(dup.polls, 0);

  assert.deepEqual(importBody(TEXT, retryFlags(stop), 'rid-2'), {
    request_id: 'rid-2', allow_duplicate: true, skip_script_check: false, source: 'paste', raw_text: TEXT.text,
  });
  const file = { kind: 'file', file: { uri: 'file:///a.pdf', name: 'a.pdf', size: 10 }, uploadId: 'up-1' };
  assert.deepEqual(importBody(file, retryFlags({ kind: 'not_script' }), 'rid-3'), {
    request_id: 'rid-3', allow_duplicate: false, skip_script_check: true, source: 'file', upload_id: 'up-1',
  });
  assert.equal(retryFlags({ kind: 'daily_limit' }), null);
});

test('reading.script(R2.15): 접수 거절 — 하루 한도는 알림, 동의 없음(403)은 따로 묻지 않고 공용 오류, 연결 끊김도 공용 오류', async () => {
  const stopFor = async (error) => {
    fakeServer({ startError: error });
    return runImport(importBody(TEXT, {}, 'r'));
  };
  const refused = await stopFor(apiError(403, 'script_split_consent_required'));
  assert.deepEqual(refused, { kind: 'not_allowed' });
  assert.deepEqual(importAlert(refused), { title: '대본을 넣지 못했어요', message: '이 작업을 할 권한이 없어요.' });

  assert.deepEqual(importAlert(await stopFor(apiError(429, 'script_split_daily_limit'))), {
    title: '오늘은 대본을 더 넣을 수 없어요',
    message: '대본은 하루 20번까지 나눌 수 있어요.\n내일 다시 넣어 주세요.',
  });
  // 나누기 자리가 없으면(429) 하루 한도가 아니라 잠시 몰린 것이다.
  const busy = await stopFor(apiError(429, 'script_upload_busy'));
  assert.deepEqual(busy, { kind: 'busy' });
  assert.deepEqual(importAlert(busy), { title: '지금은 대본을 넣을 수 없어요', message: '요청이 잠시 몰렸어요. 1분 뒤에 다시 시도해 주세요.' });
  assert.deepEqual(await stopFor(apiError(422, 'script_limit')), { kind: 'script_limit' });
  // 무료 대본 한도(SOMA-818)는 알림 대신 Pro 시트를 띄우므로 알림 문구가 없다.
  const free = await stopFor(apiError(403, 'free_script_limit'));
  assert.deepEqual(free, { kind: 'free_limit' });
  assert.equal(importAlert(free), null);
  assert.deepEqual(await stopFor(new NetworkError()), { kind: 'error', message: NETWORK });
});

test('reading.script(R2.2): 파일은 올릴 자리 → PUT → 읽기 세 단계로 올리고 upload_id 를 받는다', async () => {
  const calls = [];
  Object.assign(api, {
    createScriptUpload: async (body) => {
      calls.push(['create', body]);
      return { upload_id: 'up-1', upload_url: 'https://s3/put', content_type: 'application/octet-stream', expires_at: 'x' };
    },
    startUploadToUrl(url, uri, contentType) {
      calls.push(['put', url, uri, contentType]);
      return { result: Promise.resolve({ kind: 'uploaded' }) };
    },
    completeScriptUpload: async (id) => void calls.push(['complete', id]),
  });

  const result = await uploadScriptFile({ uri: 'file:///갈매기.pdf', name: '갈매기 3막.pdf', size: 50_000_000 });

  assert.deepEqual(result, { kind: 'uploaded', uploadId: 'up-1' });
  assert.deepEqual(calls, [
    ['create', { file_name: '갈매기 3막.pdf', byte_size: 50_000_000 }],
    ['put', 'https://s3/put', 'file:///갈매기.pdf', 'application/octet-stream'],
    ['complete', 'up-1'],
  ]);
});

test('reading.script(R2.4): 50MB 넘는 파일은 올리지 않고, 서버가 못 읽은 파일·긴 글·동의 없음은 각자의 팝업이다', async () => {
  const failing = (step, error) => {
    const calls = [];
    Object.assign(api, {
      createScriptUpload: async () => {
        calls.push('create');
        if (step === 'create') throw error;
        return { upload_id: 'up-1', upload_url: 'u', content_type: 'application/octet-stream', expires_at: 'x' };
      },
      startUploadToUrl() {
        calls.push('put');
        return { result: Promise.resolve({ kind: 'uploaded' }) };
      },
      completeScriptUpload: async () => {
        calls.push('complete');
        if (step === 'complete') throw error;
      },
    });
    return calls;
  };
  const file = { uri: 'file:///a.pdf', name: 'a.pdf', size: 1_000 };

  const big = failing(null);
  const tooLarge = await uploadScriptFile({ ...file, size: 50_000_001 });
  assert.deepEqual(importAlert(tooLarge), { title: '파일을 읽지 못했어요', message: '파일이 너무 커요. 50MB까지 열 수 있어요.' });
  assert.deepEqual(big, []);

  const scan = failing('complete', apiError(422, 'script_file_unreadable'));
  assert.deepEqual(importAlert(await uploadScriptFile(file)), {
    title: '파일을 읽지 못했어요',
    message: '대본을 읽지 못했어요. 스캔한 PDF이거나 지원하지 않는 형식일 수 있어요. 복사해서 붙여넣어 주세요.',
  });
  assert.deepEqual(scan, ['create', 'put', 'complete']);

  failing('complete', apiError(422, 'script_too_long'));
  assert.deepEqual(await uploadScriptFile(file), { kind: 'too_long' });
  failing('complete', apiError(429, 'script_upload_busy'));
  assert.deepEqual(await uploadScriptFile(file), { kind: 'unread', uploadId: 'up-1' });
  assert.deepEqual(importAlert({ kind: 'busy' }), { title: '지금은 대본을 넣을 수 없어요', message: '요청이 잠시 몰렸어요. 1분 뒤에 다시 시도해 주세요.' });
});

/** 파일 나누기 서버 흉내: 원본 읽기·올리기·접수를 한 장부에 적는다. used 에 든 upload_id 는 이미 대본이 된 원본이다. */
function fileServer({ used = [], completeErrors = [] } = {}) {
  const calls = [];
  let uploads = 1;
  const done = { status: 'succeeded', script_id: 'sc-f', failure: null };
  let n = 0;
  mock.restoreAll();
  mock.method(globalThis.crypto, 'randomUUID', () => 'rid-' + ++n);
  Object.assign(api, {
    createScriptUpload: async (body) => {
      calls.push(['create', body.file_name]);
      return { upload_id: 'up-' + ++uploads, upload_url: 'u', content_type: 'application/octet-stream', expires_at: 'x' };
    },
    startUploadToUrl() {
      calls.push(['put']);
      return { result: Promise.resolve({ kind: 'uploaded' }) };
    },
    completeScriptUpload: async (id) => {
      calls.push(['complete', id]);
      const error = completeErrors.shift();
      if (error) throw error;
    },
    importScript: async (body) => {
      calls.push(['import', body.upload_id, body.request_id]);
      // 대본이 된 원본은 새 요청이면 그 대본으로 중복이고, allow_duplicate 일 때만 422다.
      if (used.includes(body.upload_id) && body.allow_duplicate) throw apiError(422, 'script_upload_used');
      if (used.includes(body.upload_id)) return { import_id: null, duplicate_script_id: 'sc-linked' };
      return { import_id: 'imp-1', duplicate_script_id: null };
    },
    getScriptImport: async (id) => ({ id, ...done }),
  });
  return calls;
}

const PICKED = { uri: 'file:///갈매기.pdf', name: '갈매기 3막.pdf', size: 1000 };

test('reading.script(R2): 파일 [다음]은 원본 읽기를 다시 불러(읽은 원본이면 바로 204) 읽기 자리가 없던 파일도 나눈다', async () => {
  const calls = fileServer();
  const uploaded = [];
  const result = await runScriptImport({ kind: 'file', file: PICKED, uploadId: 'up-1' }, {}, (id) => uploaded.push(id));

  assert.deepEqual(result, { kind: 'saved', scriptId: 'sc-f' });
  assert.deepEqual(calls, [['complete', 'up-1'], ['import', 'up-1', 'rid-1']]);
  assert.deepEqual(uploaded, []);

  const busy = fileServer({ completeErrors: [apiError(429, 'script_upload_busy')] });
  assert.deepEqual(await runScriptImport({ kind: 'file', file: PICKED, uploadId: 'up-1' }, {}, () => {}), { kind: 'busy' });
  assert.deepEqual(busy, [['complete', 'up-1']], '읽기 자리가 없으면 접수하지 않는다');
});

test('reading.script(R2): 이미 대본이 된 원본(script_upload_used)이면 고른 파일을 다시 올려 새 upload_id·새 요청 id로 한 번 더 보낸다', async () => {
  const calls = fileServer({ used: ['up-1'] });
  const uploaded = [];

  const result = await runScriptImport({ kind: 'file', file: PICKED, uploadId: 'up-1' }, { allowDuplicate: true }, (id) => uploaded.push(id));

  assert.deepEqual(result, { kind: 'saved', scriptId: 'sc-f' });
  assert.deepEqual(calls, [
    ['complete', 'up-1'],
    ['import', 'up-1', 'rid-1'],
    ['create', '갈매기 3막.pdf'],
    ['put'],
    ['complete', 'up-2'],
    ['import', 'up-2', 'rid-2'],
  ]);
  assert.deepEqual(uploaded, ['up-2']);
});

test('reading.script(R2.12): 저장소 PUT 이 실패하면 영상 업로드 문구나 기기의 영어 오류 대신 공용 문구다', async () => {
  api.createScriptUpload = async () => ({ upload_id: 'up-1', upload_url: 'u', content_type: 'application/octet-stream', expires_at: 'x' });
  const file = { uri: 'file:///a.pdf', name: 'a.pdf', size: 1_000 };
  const complete = mock.fn();
  api.completeScriptUpload = complete;

  for (const error of [new ApiError(403, '영상 업로드에 실패했어요. 네트워크를 확인해주세요.'), new Error('The network connection was lost.')]) {
    api.startUploadToUrl = () => ({ result: Promise.reject(error) });
    assert.deepEqual(await uploadScriptFile(file), { kind: 'error', message: NETWORK });
  }
  api.startUploadToUrl = () => ({ result: Promise.resolve({ kind: 'cancelled' }) });
  assert.deepEqual(await uploadScriptFile(file), { kind: 'error', message: NETWORK });
  assert.equal(complete.mock.callCount(), 0, 'PUT 이 실패하면 읽기를 부르지 않는다');
});

test('reading.script(R2.4): 올린 원본이 없어졌으면(404 script_upload_not_found) 코드 글자 대신 파일 읽기 실패 알림이다', async () => {
  fileServer({ completeErrors: [apiError(404, 'script_upload_not_found')] });
  const stop = await runScriptImport({ kind: 'file', file: PICKED, uploadId: 'up-1' }, {}, () => {});
  assert.deepEqual(stop, { kind: 'file_unreadable' });
  assert.deepEqual(importAlert(stop), {
    title: '파일을 읽지 못했어요',
    message: '대본을 읽지 못했어요. 스캔한 PDF이거나 지원하지 않는 형식일 수 있어요. 복사해서 붙여넣어 주세요.',
  });
});

test('reading.script(R2.11): 화면을 떠나면(signal 끊김) 묻기를 멈추고 cancelled 로 끝난다 — 떠난 뒤 화면을 바꾸지 않게', async () => {
  const state = fakeServer({ jobs: [RUNNING] });
  const leave = new AbortController();
  state.onWait = () => {
    if (state.polls === 2) leave.abort();
  };

  const result = await runImport(importBody(TEXT, {}, 'r'), leave.signal);

  assert.deepEqual(result, { kind: 'cancelled' });
  assert.equal(state.polls, 2);

  const files = fileServer();
  const gone = new AbortController();
  gone.abort();
  assert.deepEqual(await runScriptImport({ kind: 'file', file: PICKED, uploadId: 'up-1' }, {}, () => {}, gone.signal), { kind: 'cancelled' });
  assert.deepEqual(files, [], '떠난 뒤에는 아무것도 보내지 않는다');
});

test('reading.script(R2.11): 원본 읽기를 기다리는 사이 뒤로 가도 나누기는 접수한다 — 일은 서버에서 계속된다(10-27)', async () => {
  const files = fileServer();
  const leave = new AbortController();
  const complete = api.completeScriptUpload;
  api.completeScriptUpload = async (id) => {
    await complete(id);
    leave.abort();
  };

  await runScriptImport({ kind: 'file', file: PICKED, uploadId: 'up-1' }, {}, () => {}, leave.signal);

  assert.deepEqual(files, [['complete', 'up-1'], ['import', 'up-1', 'rid-1']]);
});

test('reading.script(R2.7): 대본이 된 원본을 플래그 없이 다시 보내면 다시 올리지 않고 그 대본으로 R2.7 이다', async () => {
  const calls = fileServer({ used: ['up-1'] });
  const uploaded = [];

  const stop = await runScriptImport({ kind: 'file', file: PICKED, uploadId: 'up-1' }, {}, (id) => uploaded.push(id));

  assert.deepEqual(stop, { kind: 'duplicate', scriptId: 'sc-linked' });
  assert.deepEqual(calls, [['complete', 'up-1'], ['import', 'up-1', 'rid-1']]);
  assert.deepEqual(uploaded, []);
});

test('reading.script(SOMA-669): 배우가 적은 제목은 앞뒤 공백을 떼고 나누기 요청에 싣고, 비우면 싣지 않는다(서버가 정한다)', () => {
  assert.equal(importBody(TEXT, { title: '  옥상, 밤 (2차)  ' }, 'r').title, '옥상, 밤 (2차)');
  assert.ok(!('title' in importBody(TEXT, { title: '   ' }, 'r')));
  assert.ok(!('title' in importBody(TEXT, {}, 'r')));
  const file = { kind: 'file', file: { uri: 'f', name: 'a.pdf', size: 1 }, uploadId: 'up-1' };
  assert.equal(importBody(file, { title: '햄릿' }, 'r').title, '햄릿');
  assert.equal(importBody(TEXT, { title: 'x'.repeat(250) }, 'r').title.length, 200, '서버 한도(200자)로 자른다');
});

test('reading.script(SOMA-669): 다시 보낼 때(R2.7·R2.8)도 배우가 적은 제목을 지킨다', () => {
  assert.deepEqual({ ...{ title: '햄릿' }, ...retryFlags({ kind: 'duplicate', scriptId: 's' }) }, { title: '햄릿', allowDuplicate: true });
});

test('다시 올릴 때도 제목과 선택 두 가지를 유지하고, 새 원본이 이미 쓰였으면 더 올리지 않는다', async () => {
  const calls = fileServer({ used: ['up-1', 'up-2'] });
  const submit = mock.fn(api.importScript);
  api.importScript = submit;
  const uploaded = [];
  const stop = await runScriptImport(
    { kind: 'file', file: PICKED, uploadId: 'up-1' },
    { title: '  마지막 밤 ', allowDuplicate: true, skipScriptCheck: true },
    (id) => uploaded.push(id),
  );

  assert.deepEqual(stop, { kind: 'upload_used' });
  assert.deepEqual(importAlert(stop), { title: '대본을 넣지 못했어요', message: NETWORK });
  assert.deepEqual(uploaded, ['up-2']);
  assert.equal(calls.filter(([kind]) => kind === 'put').length, 1);
  assert.deepEqual(submit.mock.calls.map(({ arguments: [body] }) => body), [1, 2].map((n) => ({
    request_id: 'rid-' + n, allow_duplicate: true, skip_script_check: true, title: '마지막 밤',
    source: 'file', upload_id: 'up-' + n,
  })));
});

test('원본을 다시 올린 뒤 읽기 자리가 없으면 새 대본 접수 없이 기다린다', async () => {
  const calls = fileServer({ used: ['up-1'], completeErrors: [null, apiError(429, 'script_upload_busy')] });
  const uploaded = [];
  const stop = await runScriptImport(
    { kind: 'file', file: PICKED, uploadId: 'up-1' }, { allowDuplicate: true }, (id) => uploaded.push(id),
  );
  assert.deepEqual(stop, { kind: 'busy' });
  assert.deepEqual(uploaded, []);
  assert.deepEqual(calls, [
    ['complete', 'up-1'], ['import', 'up-1', 'rid-1'], ['create', '갈매기 3막.pdf'], ['put'], ['complete', 'up-2'],
  ]);
});

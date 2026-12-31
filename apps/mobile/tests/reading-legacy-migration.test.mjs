import assert from 'node:assert/strict';
import test, { mock } from 'node:test';

import { ApiError, NetworkError } from '../lib/api-request.ts';
import { READING_SCRIPTS_KEY } from '../lib/reading/store.ts';
import { installLegacyRunnerFakes } from './helpers/legacy-runner-hooks.mjs';

const device = installLegacyRunnerFakes();
let requestId = 0;
mock.method(globalThis.crypto, 'randomUUID', () => `rid-${++requestId}`);
const { LEGACY_MIGRATION_KEY, migrateLegacyScripts, rebuildRawText } = await import('../lib/reading/legacy-migration-runner.ts');

// ─── 옛 앱(0.1.0 이전)이 기기에 남긴 대본 ─────────────────────────────────────

const OLD_ONE = {
  id: 's_1',
  title: '옥상, 밤',
  roles: ['윤서', '태오'],
  lines: [
    { type: 'direction', text: '옥상 난간. 바람 소리.' },
    { type: 'dialogue', role: '윤서', text: '여기 있을 줄 알았어.' },
    { type: 'dialogue', role: '태오', text: '어떻게 알았어.' },
    { type: 'dialogue', role: '윤서', text: '너 힘들면 항상 높은 데로 가잖아.' },
    { type: 'dialogue', role: '태오', text: '그런가.' },
  ],
  myRoles: ['윤서'],
  index: 2,
  status: 'reading',
  dialogueCount: 4,
  startIndex: 0,
  endIndex: 4,
  maskMode: 'none',
  memorized: [1, 3, 4],
  recordings: [{ id: 'r_1', uri: 'file:///cache/Audio/recording-1.m4a', durationSec: 30, coveredCount: 2, totalCount: 4, createdAt: 1 }],
  createdAt: 1,
  updatedAt: 2,
};
const OLD_TWO = {
  id: 's_2',
  title: '제목 없는 대본',
  roles: ['지수', '민준'],
  lines: [
    { type: 'dialogue', role: '지수', text: '오래 기다렸어?' },
    { type: 'dialogue', role: '민준', text: '아니, 나도 방금 왔어.' },
    { type: 'dialogue', role: '지수', text: '다행이다.' },
    { type: 'dialogue', role: '민준', text: '응.' },
  ],
  myRoles: [],
  index: 0,
  status: 'draft',
  dialogueCount: 4,
  startIndex: 0,
  endIndex: 3,
  maskMode: 'none',
  memorized: [],
  recordings: [],
  createdAt: 3,
  updatedAt: 4,
};

/** 새 대본은 목소리가 모두 자동이라 서버 voice 는 배역 순서대로 이 순환이다. */
const VOICES = ['F1', 'M1', 'F2', 'M2', 'F3', 'M3', 'F4', 'M4', 'F5', 'M5'];

/** 서버 scenes 모양. 이관 테스트는 장면 경계를 보지 않아 첫·마지막 대사를 잇는 장면 하나로 둔다. */
function oneScene(lines, id) {
  const dialogues = lines.filter((l) => l.kind === 'dialogue');
  if (!dialogues.length) return [];
  const lineId = (l) => `${id}_l${l.ordinal}`;
  return [{ no: 1, title: null, start_line_id: lineId(dialogues[0]), end_line_id: lineId(dialogues.at(-1)), dialogue_count: dialogues.length }];
}

/** 옛 대본을 가진 폰과 리딩 API 흉내. */
function phone({ scripts = [OLD_ONE, OLD_TWO], limitAfter = Infinity, networkDown = false, memorizationFails = false, owner = 'user-a' } = {}) {
  const { storage: items, api } = device;
  items.clear();
  items.set(READING_SCRIPTS_KEY, JSON.stringify(scripts));
  device.owner = owner;
  const disk = new Set(scripts.flatMap((s) => s.recordings.map((r) => r.uri)));
  const server = { scripts: new Map(), byRequest: new Map(), memorization: [], posts: [] };
  let seq = 0;
  device.deleteFile = async (uri) => void disk.delete(uri);
  api.createReadingScript = async (body) => {
    server.posts.push(body);
    if (networkDown) throw new NetworkError();
    const existing = server.byRequest.get(body.request_id);
    if (existing) return existing;
    if (server.scripts.size >= limitAfter) throw new ApiError(422, 'script_limit', 'script_limit', 'script_limit');
    const id = `sc_${++seq}`;
    const detail = {
      id,
      title: body.title,
      source: body.source,
      characters: body.characters.map((c, i) => ({ id: `${id}_c${i}`, name: c.name, order: i, voice_preset: null, voice: VOICES[i % VOICES.length], dialogue_count: 0 })),
      lines: body.lines.map((l, i) => ({
        id: `${id}_l${l.ordinal}`,
        ordinal: l.ordinal,
        kind: l.kind,
        character_id: l.character_index === null ? null : `${id}_c${l.character_index}`,
        text: l.text,
        dialogue_no: null,
      })),
      scenes: oneScene(body.lines, id),
      recording_count: 0,
      open_session_id: null,
      last_session: null,
      created_at: 'now',
      updated_at: 'now',
    };
    server.scripts.set(id, { body, detail });
    server.byRequest.set(body.request_id, detail);
    return detail;
  };
  api.setLineMemorization = async (lineId, status) => {
    if (memorizationFails) throw new NetworkError();
    server.memorization.push({ lineId, status });
    return { line_id: lineId, status, updated_at: 'now' };
  };
  return { items, disk, server, api, remaining: () => JSON.parse(items.get(READING_SCRIPTS_KEY) ?? '[]') };
}

test('reading.script: 옛 대본의 원문은 줄에서 "이름: 대사" 꼴로 되살린다', () => {
  const raw = rebuildRawText(OLD_ONE);
  assert.equal(
    raw,
    `옥상, 밤

(옥상 난간. 바람 소리.)
윤서: 여기 있을 줄 알았어.
태오: 어떻게 알았어.
윤서: 너 힘들면 항상 높은 데로 가잖아.
태오: 그런가.`,
  );
});

test('reading.script: 옛 대본 둘(하나에 외운 줄 셋)과 녹음 하나가 있는 기기 — 서버에 대본 둘(paste), 외운 줄 셋이 memorized, 기기의 대본·녹음 파일이 없다', async () => {
  const { items, disk, server, remaining } = phone();

  const result = await migrateLegacyScripts();

  assert.deepEqual(result, { moved: 2, memorized: 3, limited: 0, failed: 0 });
  assert.equal(server.scripts.size, 2);
  for (const { body } of server.scripts.values()) {
    assert.equal(body.source, 'paste');
    assert.ok(body.raw_text.length > 0);
    assert.match(body.request_id, /^rid-/);
  }
  const [first] = [...server.scripts.values()];
  assert.equal(first.body.title, '옥상, 밤');
  assert.deepEqual(first.body.characters, [{ name: '윤서' }, { name: '태오' }]);
  // memorized 줄 번호(1, 3, 4)가 새 줄 id에 대응된다
  assert.deepEqual(
    server.memorization,
    [1, 3, 4].map((i) => ({ lineId: `${first.detail.id}_l${i + 1}`, status: 'memorized' })),
  );
  assert.deepEqual(remaining(), []);
  assert.equal(items.has(READING_SCRIPTS_KEY), false, '다 옮기면 옛 저장소 키가 없다');
  assert.equal(disk.size, 0, '옛 녹음 파일은 올리지 않고 지운다');
});

test('reading.script: 옛 대본 둘 중 하나가 한도에 걸림 — 성공한 대본만 기기에서 지워지고 걸린 대본은 남아 다음 실행에 다시 시도한다', async () => {
  const { server, remaining } = phone({ limitAfter: 1 });

  const first = await migrateLegacyScripts();
  assert.deepEqual(first, { moved: 1, memorized: 3, limited: 1, failed: 0 });
  assert.deepEqual(remaining().map((s) => s.id), ['s_2']);
  const limitedRequestId = server.posts[1].request_id;

  // 대본을 정리해 자리가 생긴 뒤 다음 실행
  server.scripts.clear();
  const second = await migrateLegacyScripts();
  assert.deepEqual(second, { moved: 1, memorized: 0, limited: 0, failed: 0 });
  assert.equal(server.posts[2].request_id, limitedRequestId, '재시도는 같은 요청 id를 쓴다');
  assert.deepEqual(remaining(), []);
});

test('reading.script: 연결이 끊기면 아무것도 지우지 않고, 다음 실행에 같은 요청 id로 다시 보낸다', async () => {
  const p = phone({ networkDown: true });

  const first = await migrateLegacyScripts();
  assert.deepEqual(first, { moved: 0, memorized: 0, limited: 0, failed: 2 });
  assert.deepEqual(p.remaining().map((s) => s.id), ['s_1', 's_2']);
  assert.equal(p.server.posts.length, 1, '첫 대본에서 연결이 끊기면 나머지는 다음 실행으로 미룬다');
  const requestId = p.server.posts[0].request_id;

  // 다음 실행 — 연결이 돌아왔다. 저장소(옛 대본·요청 id 장부)는 그대로다.
  const previous = new Map(p.items);
  const q = phone();
  q.items.set(READING_SCRIPTS_KEY, previous.get(READING_SCRIPTS_KEY));
  q.items.set(LEGACY_MIGRATION_KEY, previous.get(LEGACY_MIGRATION_KEY));
  const second = await migrateLegacyScripts();
  assert.deepEqual(second, { moved: 2, memorized: 3, limited: 0, failed: 0 });
  assert.equal(q.server.posts[0].request_id, requestId, '같은 요청 id');
  assert.equal(q.server.scripts.size, 2);
});

test('reading.script: 같은 요청 id·같은 본문으로 두 번 보내도 서버 대본은 하나이고 두 응답의 대본 id가 같다', async () => {
  const { server, api } = phone({ scripts: [OLD_ONE], memorizationFails: true });

  const first = await migrateLegacyScripts();
  assert.deepEqual(first, { moved: 0, memorized: 0, limited: 0, failed: 1 }, '암기 저장이 실패하면 대본은 기기에 남긴다');
  assert.equal(server.scripts.size, 1);

  api.setLineMemorization = async (lineId, status) => {
    server.memorization.push({ lineId, status });
    return { line_id: lineId, status, updated_at: 'now' };
  };
  const second = await migrateLegacyScripts();
  assert.deepEqual(second, { moved: 1, memorized: 3, limited: 0, failed: 0 });
  assert.equal(server.scripts.size, 1, '행 하나');
  assert.equal(server.posts[0].request_id, server.posts[1].request_id);
  assert.equal(server.posts.length, 2);
});

test('reading.script: 처음 옮기기를 시작한 계정의 대본이라, 다른 사람이 로그인하면 보내지도 지우지도 않는다', async () => {
  const { server, remaining } = phone({ limitAfter: 1 });
  await migrateLegacyScripts();
  assert.deepEqual(remaining().map((s) => s.id), ['s_2']);

  server.scripts.clear();
  for (const other of ['user-b', null]) {
    device.owner = other;
    assert.deepEqual(await migrateLegacyScripts(), { moved: 0, memorized: 0, limited: 0, failed: 0 });
  }
  assert.equal(server.posts.length, 2);
  assert.deepEqual(remaining().map((s) => s.id), ['s_2']);

  device.owner = 'user-a';
  assert.equal((await migrateLegacyScripts()).moved, 1, '처음 사람이 돌아오면 마저 옮긴다');
});

test('reading.script: 옮기는 도중에 다른 사람이 로그인하면 남은 대본을 보내지 않는다', async () => {
  const { server, remaining } = phone();
  const createScript = device.api.createReadingScript;
  device.api.createReadingScript = async (body) => {
    const detail = await createScript(body);
    device.owner = 'user-b';
    return detail;
  };
  const result = await migrateLegacyScripts();
  assert.equal(server.posts.length, 1);
  assert.deepEqual(remaining().map((s) => s.id), ['s_2']);
  assert.equal(result.failed, 1);
});

test('reading.script: 옛 대본이 없으면 아무 요청도 보내지 않는다', async () => {
  const { server } = phone({ scripts: [] });
  assert.deepEqual(await migrateLegacyScripts(), { moved: 0, memorized: 0, limited: 0, failed: 0 });
  assert.equal(server.posts.length, 0);
});

test('옛 대본 소유자가 다르면 녹음 파일을 지우거나 요청 장부를 고치지 않는다', async () => {
  const { items, disk, server } = phone({ owner: 'user-b' });
  items.set(LEGACY_MIGRATION_KEY, JSON.stringify({ owner: 'user-a', requestIds: { s_1: 'rid-old' }, rejected: {} }));
  const before = new Map(items);

  assert.deepEqual(await migrateLegacyScripts(), { moved: 0, memorized: 0, limited: 0, failed: 0 });
  assert.deepEqual(items, before);
  assert.deepEqual([...disk], [OLD_ONE.recordings[0].uri]);
  assert.deepEqual(server.posts, []);
});

test('옛 대본의 422 거절은 사유와 요청 번호를 남기고, 다음 실행에는 보내지 않는다', async () => {
  const { items, api, remaining } = phone({ scripts: [OLD_TWO] });
  const posts = [];
  api.createReadingScript = async (body) => {
    posts.push(body);
    throw new ApiError(422, 'invalid_characters', 'invalid_characters', 'invalid_characters');
  };

  assert.deepEqual(await migrateLegacyScripts(), { moved: 0, memorized: 0, limited: 0, failed: 1 });
  assert.equal(items.get(LEGACY_MIGRATION_KEY), JSON.stringify({
    owner: 'user-a', requestIds: { s_2: posts[0].request_id }, rejected: { s_2: 'invalid_characters' },
  }));
  assert.deepEqual(await migrateLegacyScripts(), { moved: 0, memorized: 0, limited: 0, failed: 0 });
  assert.equal(posts.length, 1);
  assert.deepEqual(remaining(), [OLD_TWO]);
});

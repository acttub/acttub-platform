import assert from 'node:assert/strict';
import test from 'node:test';
import { httpResponses, id, sample } from './helpers/api-upload-task.mjs';
import { validate } from './helpers/practice-api.mjs';

test('예시는 필수 칸과 배열 한 건을 채우고 날짜·식별자와 첫 선택지를 고정한다', () => {
  const properties = {
    id: { type: 'string', format: 'uuid' },
    day: { type: 'string', format: 'date' },
    time: { type: 'string', format: 'date-time' },
    tags: { type: 'array', items: { enum: ['a', 'b'] } },
    count: { anyOf: [{ type: 'null' }, { type: 'integer', minimum: 3 }] },
    kind: { oneOf: [{ const: 'first' }, { const: 'last' }] },
    data: { $ref: '#/components/schemas/JsonNode' },
    optional: { type: 'string' },
  };
  const schema = { type: 'object', properties, required: Object.keys(properties).slice(0, -1) };
  assert.deepEqual(sample(schema), {
    id: id(1), day: '2026-10-20', time: '2026-10-20T00:00:00Z', tags: ['a'], count: 3, kind: 'first', data: {},
  });
  const recording = sample('ReadingSessionRecording');
  assert.equal(recording.line_id, id(1));
  validate(recording, { $ref: '#/components/schemas/ReadingSessionRecording' });
});

test('참조·필수값·선택지·글자 수를 검사하고 JsonNode의 내용은 제한하지 않는다', () => {
  const schema = {
    type: 'object', additionalProperties: false, required: ['id', 'tag'],
    properties: {
      id: { type: 'string', format: 'uuid' },
      tag: { anyOf: [{ type: 'null' }, { type: 'string', maxLength: 1 }] },
      data: { $ref: '#/components/schemas/JsonNode' },
    },
  };
  validate({ id: id(2), tag: '😀', data: [false, 0] }, schema);
  for (const body of [{}, { id: 'x', tag: null }, { id: id(2), tag: 'ab' }, { id: id(2), tag: null, extra: true }]) {
    assert.throws(() => validate(body, schema, 'request'), /request/);
  }
});

test('예정된 순서대로 성공 응답만 명세로 검사한다', async (t) => {
  const path = '/v2/auth/providers';
  const calls = httpResponses(t, [{ path, status: 422, body: { reason: 'invalid' } }, { path, body: {} }]);
  assert.equal((await fetch(`https://api.test${path}`)).status, 422);
  await assert.rejects(fetch(`https://api.test${path}`), /response/);
  assert.deepEqual(calls.map(call => call.path), [path]);
});

test('날짜 형식과 하한을 검사하고 리딩 예시도 같은 하한을 지킨다', () => {
  assert.throws(() => validate('2026-02-30', { type: 'string', format: 'date' }));
  const session = sample('ReadingSession');
  const schema = { $ref: '#/components/schemas/ReadingSession' };
  validate(session, schema);
  assert.throws(() => validate({ ...session, chunk_lines: 1 }, schema), /chunk_lines/);
});

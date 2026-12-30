import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { registerHooks } from 'node:module';
import Ajv from 'ajv/dist/2020.js';
import addFormats from 'ajv-formats';

// Only native boundaries are replaced. api.ts, request/auth layers and screen rules run unchanged.
const nativeModules = {
  'expo-constants': 'export default { expoConfig: { version: "0.1.0" } };',
  // 스트림 fetch 는 시험에서 "스트림 없음"(404)으로 답해 일반 호출로 돌아가게 한다.
  'expo/fetch': 'export const fetch = async () => new Response("", { status: 404 });',
  'expo-file-system/legacy': 'export const FileSystemUploadType = { BINARY_CONTENT: 0 }; export const createUploadTask = (...args) => globalThis.__createUploadTask(...args);',
  '@react-native-async-storage/async-storage': 'export default { getAllKeys: async () => ["device.installed"], setItem: async () => {} };',
  'expo-secure-store': 'const values = new Map(); export const getItemAsync = async k => values.get(k) ?? null; export const setItemAsync = async (k,v) => { values.set(k,v); }; export const deleteItemAsync = async k => { values.delete(k); };',
};
registerHooks({
  resolve(specifier, context, next) {
    if (nativeModules[specifier]) return { url: `data:text/javascript,${encodeURIComponent(nativeModules[specifier])}`, shortCircuit: true };
    if (specifier.startsWith('@/')) specifier = new URL(`../../${specifier.slice(2)}.ts`, import.meta.url).href;
    if (specifier.startsWith('.') && !/\.[cm]?[jt]sx?$/.test(specifier)) {
      const file = new URL(`${specifier}.ts`, context.parentURL);
      if (existsSync(file)) specifier = file.href;
    }
    return next(specifier, context);
  },
});

export const { api } = await import('../../lib/api.ts');
export const spec = JSON.parse(readFileSync(new URL('../../../api/spec/openapi.json', import.meta.url), 'utf8'));
// 서버의 JsonNode는 값의 모양을 제한하지 않는다.
spec.components.schemas.JsonNode = { example: {} };

const ajv = new Ajv({ strictSchema: false, ownProperties: true });
addFormats(ajv);
const validators = new WeakMap();

export function validate(value, schema, at = '$') {
  // 명세 안의 참조는 #/components/schemas/… 에서 시작한다.
  if (!validators.has(schema)) validators.set(schema, ajv.compile({ ...schema, components: spec.components }));
  const check = validators.get(schema);
  assert.ok(check(value), ajv.errorsText(check.errors, { dataVar: at }));
}

export function httpResponses(t, responses) {
  const calls = [];
  t.mock.method(globalThis, 'fetch', async (url, init = {}) => {
    const path = new URL(url).pathname;
    const method = (init.method ?? 'GET').toLowerCase();
    const route = Object.keys(spec.paths).find(p => new RegExp(`^${p.replace(/\{[^}]+\}/g, '[^/]+')}$`).test(path));
    assert.ok(route && spec.paths[route][method], `${method.toUpperCase()} ${path} must exist in server OpenAPI`);
    const operation = spec.paths[route][method];
    const requestSchema = operation.requestBody?.content?.['application/json']?.schema;
    if (requestSchema) validate(JSON.parse(init.body), requestSchema, 'request');
    const response = responses.shift();
    assert.ok(response, `unexpected ${method} ${path}`);
    if (response.path) assert.equal(path, response.path);
    const status = response.status ?? 200;
    const responseSchema = operation.responses[String(status)]?.content?.['application/json']?.schema;
    // CONTRACT §6-2: reason-code errors are not described by the validation-array schema.
    if (responseSchema && status < 400) validate(response.body, responseSchema, 'response');
    calls.push({ path, method, body: init.body ? JSON.parse(init.body) : null, headers: new Headers(init.headers), url: String(url) });
    return status === 204 ? new Response(null, { status }) : Response.json(response.body, { status });
  });
  t.after(() => assert.equal(responses.length, 0, 'all planned HTTP responses consumed'));
  return calls;
}

export const id = n => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
export const practice = (over = {}) => ({
  id: id(1), root_id: id(1), ordinal: 1, video_id: id(2), stage: 'conversing', close_reason: null,
  experience_version: 'three_layers_v1', situation: '이별 직후', character: '친구', goal: '붙잡기',
  blockage_category: '그 외', blockage_detail: '그 외', blockage_note: null, created_at: '2026-09-21T02:00:00Z',
  analysis_status: 'partial', conversation_id: null, conversation_status: null, conversation_count: 0,
  note_id: null, note_title: null, note_kind: null,
  job: { id: id(3), status: 'succeeded', failure_reason: null, attempt_count: 1 }, previous_conversations: [], ...over,
});
export const video = (over = {}) => ({
  id: id(2), duration_ms: 30_000, byte_size: 1024, content_type: 'video/mp4', favorite: false, purged_at: null,
  created_at: '2026-09-21T02:00:00Z', usage: { practice_count: 1, entry_count: 0 },
  playback_url: 'https://storage.test/signed.mp4', playback_expires_at: '2026-09-21T02:10:00Z', poster_url: null, ...over,
});

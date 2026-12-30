import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { beforeEach, mock, test } from 'node:test';

// 소리 파일 받기의 서버 호출과 파일만 가짜로 바꾼다. 파일 이름 규칙(speech-key·speech-file)과 받기 순서는 진짜를 쓴다.
globalThis.__cloudRuntimeTest = {};
const s = globalThis.__cloudRuntimeTest;
const fakes = {
  'expo-file-system': `const s = globalThis.__cloudRuntimeTest;
    export const Paths = { cache: { uri: 'file:///cache' } };
    export class File {
      constructor(...parts) { this.uri = parts.map((p) => (typeof p === 'string' ? p : p.uri)).join('/'); }
      get exists() { return s.files.has(this.uri); }
      delete() { s.files.delete(this.uri); }
      moveSync(target) { s.files.set(target.uri, s.files.get(this.uri)); s.files.delete(this.uri); }
      static async downloadFileAsync(url, file) {
        s.downloads.push([url, file.uri]);
        s.files.set(file.uri, 'half');
        await s.network;
        if (s.fails) throw new Error('connection lost');
        s.files.set(file.uri, 'whole');
        return file;
      }
    }`,
  '@/lib/api': `const s = globalThis.__cloudRuntimeTest;
    export const api = {
      async synthesizeCloudVoice(line) { s.asked.push(line); return { audio_url: 'https://cdn.test/' + line.lineId + '.mp3' }; },
      async getExampleAudio() { return null; },
    };`,
};
registerHooks({
  resolve(specifier, context, next) {
    if (/\/reading\/(cloud-voice-runtime|example-audio-runtime|download-file)\.ts$/.test(context.parentURL ?? '')) {
      if (fakes[specifier]) return { url: `data:text/javascript,${encodeURIComponent(fakes[specifier])}`, shortCircuit: true };
      if (specifier.startsWith('@/')) return next(new URL(`../${specifier.slice(2)}.ts`, import.meta.url).href, context);
    }
    return next(specifier, context);
  },
});
const { synthesizeCloudSpeech } = await import('../lib/reading/cloud-voice-runtime.ts');
const line = (more) => ({ text: '가지 마', preset: 'F2', lang: 'ko', lineId: 'l1', part: 0, ...more });
const from = { scriptId: 's1', sessionId: 'r1' };
const { exampleLineUri } = await import('../lib/reading/example-audio-runtime.ts');
const flush = () => new Promise((resolve) => setImmediate(resolve));

beforeEach(() => {
  Object.assign(s, { files: new Map(), downloads: [], asked: [], network: Promise.resolve(), fails: false });
});

/** 받는 중에 붙잡아 둔다. 돌려준 함수를 부르면 다 받는다. */
function holdNetwork() {
  let release;
  s.network = new Promise((resolve) => (release = resolve));
  return release;
}

test('줄 id 와 조각 번호로 받아 대본 캐시에 두고, 글과 목소리가 같은 줄은 다시 묻지 않는다', async () => {
  const first = await synthesizeCloudSpeech(line({ lineId: 'l4', part: 1 }), from);

  assert.match(first, /^file:\/\/\/cache\/.*s1.*$/);
  assert.deepEqual(s.asked, [{ sessionId: 'r1', lineId: 'l4', part: 1 }]);
  assert.deepEqual(s.downloads.map(([url]) => url), ['https://cdn.test/l4.mp3']);
  assert.deepEqual([...s.files], [[first, 'whole']]);

  assert.equal(await synthesizeCloudSpeech(line({ lineId: 'l9' }), { ...from, sessionId: 'r2' }), first);
  assert.equal(s.asked.length, 1);

  const other = await synthesizeCloudSpeech(line({ preset: 'M1' }), from);
  assert.notEqual(other, first);
  assert.equal(s.asked.length, 2);
});

test('서버의 음성 모델이 바뀌면 폰에 받아 둔 옛 음성을 틀지 않고 새로 받는다', async () => {
  const before = await synthesizeCloudSpeech(line(), { ...from, model: 'a' });
  assert.equal(await synthesizeCloudSpeech(line(), { ...from, model: 'a' }), before);
  assert.equal(s.asked.length, 1);

  assert.notEqual(await synthesizeCloudSpeech(line(), { ...from, model: 'b' }), before);
  assert.equal(s.asked.length, 2);
});

test('받다가 끊긴 음성은 완성본으로 남지 않아, 다음에 다시 받는다', async () => {
  s.fails = true;
  await assert.rejects(synthesizeCloudSpeech(line(), from));
  assert.deepEqual([...s.files], []);

  s.fails = false;
  const uri = await synthesizeCloudSpeech(line(), from);
  assert.equal(s.files.get(uri), 'whole');
});

test('받다가 앱이 꺼져 남은 조각은 완성본으로 보지 않고 버린다', async () => {
  const release = holdNetwork();
  const work = synthesizeCloudSpeech(line(), from);
  await flush();
  const [left] = [...s.files.keys()];
  release();
  const uri = await work;
  assert.notEqual(left, uri);

  s.files = new Map([[left, 'half']]);
  assert.equal(await synthesizeCloudSpeech(line(), from), uri);
  assert.deepEqual([...s.files], [[uri, 'whole']]);
});

test('예시 음성을 기다리다 그만둔 줄은 받는 중인 파일을 완성본으로 틀지 않고, 받던 것을 이어서 기다린다', async () => {
  mock.timers.enable({ apis: ['setTimeout'] });
  try {
    const release = holdNetwork();
    const audio = { exampleId: 'ex1', lines: new Map([['l1', { url: 'https://cdn.test/a/l1.mp3' }]]) };
    const first = exampleLineUri(audio, 'l1');
    const gaveUp = assert.rejects(first, /timeout/);
    mock.timers.tick(15_000);
    await gaveUp;

    let uri = null;
    const again = exampleLineUri(audio, 'l1').then((got) => (uri = got));
    await flush();
    assert.equal(uri, null);
    release();
    await again;
    assert.equal(s.files.get(uri), 'whole');
    assert.equal(s.downloads.length, 1);
  } finally {
    mock.timers.reset();
  }
});

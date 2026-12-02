import assert from 'node:assert/strict';
import { readFileSync, readdirSync, statSync } from 'node:fs';
import path from 'node:path';
import test from 'node:test';

// 번역 키는 앱 코드가 읽는 것만 둔다. 화면을 바꾸거나 지우며 남긴 키가 두 번 크게 쌓였다(10-01 #450, 11-24 #1424).
// 앱 코드(app·components·hooks·lib)가 아래 셋 가운데 하나로 읽으면 쓰는 키다.
// - 키 전체를 글자로 적는다: t('invite.title'), { title: 'invite.title' }
// - 조상 경로를 글자로 적는다: 'invite'
// - 템플릿 글자의 앞부분으로 읽는다: t(`scriptCocreate.chip${…}`)
// 이미 남아 있던 키는 unused-locale-keys.txt 에 까닭·만료일과 함께 두고, 새로 생기는 것만 막는다.
const appRoot = path.resolve(import.meta.dirname, '..');
const { default: ko } = await import('../locales/ko.ts');

function leafPaths(obj, prefix = '') {
  return Object.entries(obj).flatMap(([key, value]) => {
    const keyPath = prefix ? `${prefix}.${key}` : key;
    return value && typeof value === 'object' && !Array.isArray(value) ? leafPaths(value, keyPath) : [keyPath];
  });
}

function sourceFiles(dir) {
  return readdirSync(dir).flatMap((name) => {
    const file = path.join(dir, name);
    if (statSync(file).isDirectory()) return sourceFiles(file);
    return /\.tsx?$/.test(name) ? [file] : [];
  });
}

function readsInCode() {
  const literals = new Set();
  const prefixes = new Set();
  for (const dir of ['app', 'components', 'hooks', 'lib']) {
    for (const file of sourceFiles(path.join(appRoot, dir))) {
      const source = readFileSync(file, 'utf8');
      for (const match of source.matchAll(/['"`]([A-Za-z][\w.]*)['"`]/g)) literals.add(match[1]);
      for (const match of source.matchAll(/`([A-Za-z][\w.]*)\$\{/g)) prefixes.add(match[1]);
    }
  }
  return { literals, prefixes };
}

function isRead(key, { literals, prefixes }) {
  const parts = key.split('.');
  for (let end = 1; end <= parts.length; end++) {
    if (literals.has(parts.slice(0, end).join('.'))) return true;
  }
  return [...prefixes].some((prefix) => key.startsWith(prefix));
}

// 줄 모양은 「<키> 만료 <YYYY-MM-DD> <까닭>」이다.
function knownUnused() {
  const lines = readFileSync(path.join(appRoot, 'tests', 'unused-locale-keys.txt'), 'utf8').split('\n');
  const entries = new Map();
  for (const line of lines) {
    if (!line.trim() || line.startsWith('#')) continue;
    const match = line.match(/^(\S+) 만료 (\d{4}-\d{2}-\d{2}) (\S.*)$/);
    assert.ok(match, `unused-locale-keys.txt 의 줄이 「<키> 만료 <YYYY-MM-DD> <까닭>」 꼴이 아니다: ${line}`);
    entries.set(match[1], match[2]);
  }
  return entries;
}

const reads = readsInCode();
const unused = leafPaths(ko).filter((key) => !isRead(key, reads));
const known = knownUnused();

test('번역 키: 앱 코드가 읽지 않는 키를 새로 남기지 않는다', () => {
  const added = unused.filter((key) => !known.has(key));
  assert.deepEqual(
    added,
    [],
    '앱 코드가 읽지 않는 번역 키다. 쓰던 화면을 지웠으면 locales/ko.ts·en.ts 에서 같이 지운다. '
      + '키를 동적으로 만든다면 t(`접두사${…}`)처럼 앞부분을 글자로 남겨야 이 검사가 찾는다.',
  );
});

test('번역 키: 남아 있던 키 목록은 줄기만 한다', () => {
  const today = new Date().toISOString().slice(0, 10);
  for (const [key, expires] of known) {
    assert.ok(unused.includes(key), `${key} 는 이제 읽히거나 지워졌다 — unused-locale-keys.txt 에서 지운다`);
    assert.ok(expires >= today, `${key} 의 예외가 ${expires} 에 만료됐다 — 키를 지우거나 날짜를 미룬다`);
  }
});

test('번역 키: 세 가지 읽는 꼴을 모두 찾는다', () => {
  assert.ok(isRead('login.google', reads), '키 전체');
  assert.ok(isRead('scriptCocreate.chipShorterText', reads), '템플릿 앞부분');
  assert.ok(isRead('a.b.c', { literals: new Set(['a.b']), prefixes: new Set() }), '조상 경로');
  assert.ok(!isRead('a.bc', { literals: new Set(['a.b']), prefixes: new Set() }), '조상은 점 단위로만 본다');
});

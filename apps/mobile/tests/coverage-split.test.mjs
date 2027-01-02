import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import test from 'node:test';

// 커버리지는 파일마다 한 러너만 잰다. node --test(test:coverage)와 jest(test:screens)가 같은 파일을 재면 분기 번호
// 체계가 달라 보고서를 합칠 때 분기가 두 벌로 잡힌다. node --test 는 타입 스트리핑이라 .tsx 를 불러오지 못하므로 .ts 만 잰다.
const appRoot = path.resolve(import.meta.dirname, '..');
const pkg = JSON.parse(readFileSync(path.join(appRoot, 'package.json'), 'utf8'));
const nodeExcludes = [...pkg.scripts['test:coverage'].matchAll(/--test-coverage-exclude='([^']+)'/g)].map((m) => m[1]);
const jestCollects = pkg.jest.collectCoverageFrom;

function sourceFiles(dir) {
  return readdirSync(path.join(appRoot, dir), { withFileTypes: true }).flatMap((entry) => {
    const rel = path.posix.join(dir, entry.name);
    if (entry.isDirectory()) return entry.name === 'node_modules' ? [] : sourceFiles(rel);
    return /\.tsx?$/.test(entry.name) ? [rel] : [];
  });
}

export function overlap(files, excludes, collects) {
  const byNode = files.filter((file) => file.endsWith('.ts') && !excludes.some((glob) => path.matchesGlob(file, glob)));
  return byNode.filter((file) => collects.some((glob) => !glob.startsWith('!') && path.matchesGlob(file, glob)));
}

test('node --test 와 jest 가 같은 파일의 커버리지를 재지 않는다', () => {
  const files = ['app', 'components', 'hooks', 'lib'].flatMap(sourceFiles);
  assert.deepEqual(
    overlap(files, nodeExcludes, jestCollects),
    [],
    'lib 의 .ts 는 node --test(tests/*.test.mjs)가, 화면·컴포넌트·훅과 lib 의 .tsx 는 jest(tests/**/*.test.tsx)가 잰다. '
      + 'package.json 의 test:coverage --test-coverage-exclude 와 jest.collectCoverageFrom 이 겹치지 않게 고친다.',
  );
});

test('겹침을 알아본다', () => {
  assert.deepEqual(overlap(['lib/a.ts', 'lib/b.tsx', 'app/c.ts'], ['app/**'], ['app/**/*.{ts,tsx}', 'lib/**/*.tsx']), []);
  assert.deepEqual(overlap(['lib/a.ts'], [], ['lib/**/*.{ts,tsx}']), ['lib/a.ts']);
  assert.deepEqual(overlap(['hooks/h.ts'], ['app/**'], ['hooks/**/*.{ts,tsx}']), ['hooks/h.ts']);
});

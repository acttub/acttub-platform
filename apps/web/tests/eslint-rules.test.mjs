import assert from 'node:assert/strict';
import test from 'node:test';
import { ESLint } from 'eslint';
import { guardChecks } from '../../../packages/shared/tests/eslint-checks.mjs';

const { violations, readsSourceText } = guardChecks(ESLint, import.meta.dirname);

test("소스 글 읽기를 알아본다", async () => {
  assert.ok(await readsSourceText('const s = readFileSync(new URL("../next.config.ts", import.meta.url), "utf8");'));
  assert.ok(await readsSourceText('readFileSync(path.join(appRoot, "src", "app", "page.tsx"), "utf8")'));
  assert.ok(await readsSourceText('const s = readFileSync(join(root, "src/features/x.ts"), "utf8");'));
  assert.ok(!await readsSourceText('readFileSync(new URL("../../api/src/main/resources/a.md", import.meta.url), "utf8")'));
  assert.ok(!await readsSourceText('readFileSync(new URL("../../api/modules/billing/src/main/java/A.java", import.meta.url), "utf8")'));
  assert.ok(!await readsSourceText('readFileSync(new URL("../ANALYTICS.md", import.meta.url), "utf8")'));
  assert.ok(!await readsSourceText('readFileSync(path.join(repoRoot, "apps", "mobile", "app.json"), "utf8")'));
  assert.ok(!await readsSourceText('await import("../src/lib/x.ts"); readFileSync(new URL("../ANALYTICS.md", import.meta.url));'));
  assert.ok(!await readsSourceText('import { x } from "../src/lib/x.ts";\nreadFileSync(new URL("./fixtures/a.json", import.meta.url));'));
});

test('소스 읽기를 그만둔 시험의 예외를 지우도록 알린다', async () => {
  assert.deepEqual(await violations('tests/seo-noindex-guard.test.mjs', 'const example = 1;'), ['acttub/test-style']);
});

import assert from 'node:assert/strict';
import test from 'node:test';
import { ESLint } from 'eslint';
import { guardChecks } from '../../../packages/shared/tests/eslint-checks.mjs';

const { eslint, violations, readsSourceText } = guardChecks(ESLint, import.meta.dirname);

test('소스 글 읽기를 알아본다', async () => {
  assert.ok(await readsSourceText("const read = (rel) => readFileSync(new URL(`../${rel}`, import.meta.url), 'utf8');\nread('app/(tabs)/index.tsx');"));
  assert.ok(await readsSourceText("readFileSync(new URL('../hooks/use-reading-stt.ts', import.meta.url), 'utf8')"));
  assert.ok(await readsSourceText("const DIRS = ['app', 'components'];\nreadFileSync(new URL(`${dir}/${f}`, root), 'utf8');"));
  assert.ok(await readsSourceText("readFileSync(new URL('../app.config.js', import.meta.url), 'utf8')"));
  assert.ok(await readsSourceText("readFileSync(path.join(appRoot, 'plugins/with-large-heap.js'), 'utf8')"));
  assert.ok(await readsSourceText("require('fs').readFileSync(require('path').join(__dirname, '../../components/x.tsx'), 'utf8')"));
  assert.ok(!await readsSourceText("readFileSync(new URL('../app.json', import.meta.url), 'utf8')"));
  assert.ok(!await readsSourceText("readFileSync(new URL('../../api/spec/openapi.json', import.meta.url), 'utf8')"));
  assert.ok(!await readsSourceText("import { x } from '../lib/x.ts';\nreadFileSync(new URL('./fixtures/a.json', import.meta.url));"));
  assert.ok(!await readsSourceText("const { x } = await import('../lib/x.ts');\nreadFileSync(new URL('../app.json', import.meta.url));"));
  assert.ok(!await readsSourceText("const configure = require('../app.config.js');\nreadFileSync(new URL('../app.json', import.meta.url));"));
  assert.ok(!await readsSourceText("assert.ok(plugins.includes('./plugins/with-large-heap.js'));\nreadFileSync(new URL('../app.json', import.meta.url));"));
});

test('앱 코드와 시험 전체가 acttub ESLint 규칙을 지킨다', async () => {
  const results = await eslint.lintFiles(['{app,components,hooks,lib}/**/*.{ts,tsx}', 'tests/**/*.{mjs,ts,tsx}']);
  const errors = ESLint.getErrorResults(results);
  if (errors.length) assert.fail(await (await eslint.loadFormatter()).format(errors));
});

test('계측 SDK의 하위 경로와 PostHog 이벤트 호출은 지정한 곳에서만 쓴다', async () => {
  for (const code of [
    "import analytics from '@react-native-firebase/analytics';",
    "import('posthog-react-native/client');",
    "const { PostHog } = require('posthog-react-native');",
    "postHog.capture('x');",
  ]) assert.deepEqual(await violations('app/example.tsx', code), ['acttub/analytics-boundary']);
  assert.deepEqual(await violations('lib/analytics.ts', "require('@react-native-firebase/analytics'); postHog.capture(name, params);"), []);
  assert.deepEqual(await violations('lib/posthog.ts', "import { PostHog } from 'posthog-react-native';"), []);
  assert.deepEqual(await violations('lib/example.ts', "import x from 'posthog-react-native-session-replay'; postHog.touch(e);"), []);
});

test('스크린리더 숨김 속성은 같은 태그에 붙인다', async () => {
  const check = code => violations('components/example.tsx', code);
  assert.deepEqual(await check('<View accessibilityElementsHidden={busy === null}><Text importantForAccessibility="auto" /></View>'), ['acttub/screen-reader-hidden']);
  assert.deepEqual(await check("<Pressable onPress={() => open()} accessibilityElementsHidden={hidden} importantForAccessibility={hidden ? 'no-hide-descendants' : 'auto'} />"), []);
});

test('iOS에서 막는 조건의 일부라도 밀기 조건에서 빠지거나 뒤로 키로만 물으면 잡는다', async () => {
  const check = code => violations('app/example.tsx', code);
  for (const code of [
    'usePreventRemove(!leaving && (waitPanel || backStep !== null), () => {});',
    'usePreventRemove(working || pasteDirty, () => {}); <Stack.Screen options={{ gestureEnabled: !working }} />',
    "BackHandler.addEventListener('hardwareBackPress', () => { void confirm({}); return true; });",
    "useWaitExit(working || Platform.OS !== 'ios', '/x');",
  ]) assert.deepEqual(await check(code), ['acttub/ios-swipe-back']);
  assert.deepEqual(await check("useWaitExit(phase === 'making' && Platform.OS !== 'ios', '/x');"), []);
  assert.deepEqual(await check("useWaitExit(step === 'generating', '/x'); <Stack.Screen options={{ gestureEnabled: step !== 'generating' }} />"), []);
});

test('오늘을 기기 날짜로 정하면 앱 코드와 시험 도우미 모두에서 잡는다', async () => {
  const today = 'const now = new Date(); const year = now.getFullYear();';
  for (const file of ['app/example.tsx', 'lib/example.ts', 'tests/helpers/example.ts', 'tests/screens/example.test.tsx']) {
    assert.deepEqual(await violations(file, today), ['acttub/device-date'], file);
  }
  assert.deepEqual(await violations('lib/example.ts', 'new Date().setHours(0, 0, 0, 0);'), ['acttub/device-date']);
  assert.deepEqual(await violations('lib/example.ts', 'const year = at.getUTCFullYear(); const today = kstDayKey();'), []);
  assert.deepEqual(await violations('lib/time-label.ts', today), []);
});

test('소스 읽기를 그만둔 시험의 예외를 지우도록 알린다', async () => {
  assert.deepEqual(await violations('tests/coverage-split.test.mjs', 'const example = 1;'), ['acttub/test-style']);
});

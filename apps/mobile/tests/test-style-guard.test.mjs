import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { test } from 'node:test';

const testsRoot = import.meta.dirname;

const READS_FILE = /\breadFile(?:Sync)?\s*\(/;
const SOURCE_PATH =
  /["'`](?:\.\.\/)*(?:(?:app|components|hooks|lib|constants|locales)(?:\/[^"'`\n]*)?|[^"'`\n]*\.tsx?|[^"'`\n]*app\.config\.js|plugins\/[^"'`\n]*\.js)["'`]/;
const IMPORTS = [
  /^\s*import\s[^;]*?from\s*["'`][^"'`]+["'`];?/gms,
  /^\s*import\s*["'`][^"'`]+["'`];?/gm,
  /\bimport\s*\(\s*["'`][^"'`]+["'`]\s*\)/g,
  /\brequire\s*\(\s*["'`][^"'`]+["'`]\s*\)/g,
];

const LEGACY = {
  expires: '2027-03-31',
  reason: '검사 전에 쓴 소스 글자 맞춤이다. 실행·렌더 테스트로 바꾼다(SOMA-1374).',
  files: [
    'account-748-onboarding.test.mjs',
    'account-deletion.test.mjs',
    'advance-log.test.mjs',
    'analytics-user-id.test.mjs',
    'android-release-config.test.mjs',
    'app-bootstrap.test.mjs',
    'app-config-939.test.mjs',
    'audio-dispose.test.mjs',
    'challenge-ended-712.test.mjs',
    'challenge-entry-screens.test.mjs',
    'challenge-funnel-events.test.mjs',
    'challenge-notify-screens.test.mjs',
    'challenge-react-screens.test.mjs',
    'challenge-screens.test.mjs',
    'challenge-share-819.test.mjs',
    'challenge-viewer-738.test.mjs',
    'chunk-lines-938.test.mjs',
    'cloud-voice-contract.test.mjs',
    'coach-ui-656.test.mjs',
    'coaching-entry-748.test.mjs',
    'community-screens.test.mjs',
    'components/spotlight-guide.test.tsx',
    'continue-split-672.test.mjs',
    'crashlytics-config.test.mjs',
    'first-time-user-tabbar.test.mjs',
    'first-user-flash-932.test.mjs',
    'format-clip-duration.test.mjs',
    'home-748-guide.test.mjs',
    'home-748-today.test.mjs',
    'home-board.test.mjs',
    'in-app-recording.test.mjs',
    'kakao-open-url.test.mjs',
    'launch-splash.test.mjs',
    'line-new-back.test.mjs',
    'logout-stack.test.mjs',
    'mascot-poses.test.mjs',
    'memory-screen.test.mjs',
    'monologue-chunks-934.test.mjs',
    'navigation-bar-buttons.test.mjs',
    'navigation-guard.test.mjs',
    'note-cheer.test.mjs',
    'pen-home-coaching.test.mjs',
    'pen-pipeline-ui.test.mjs',
    'pen-practice-chat.test.mjs',
    'pen-v2-account.test.mjs',
    'poster.test.mjs',
    'practice-coach.test.mjs',
    'practice-counted-773.test.mjs',
    'practice-journal.test.mjs',
    'practice-screens-coach.test.mjs',
    'practice-screens.test.mjs',
    'practice-title-poster.test.mjs',
    'profile-grid-empty-cell.test.mjs',
    'reading-748-screens.test.mjs',
    'reading-ahead-window-1000.test.mjs',
    'reading-background.test.mjs',
    'reading-cleanup-664.test.mjs',
    'reading-cloud-stt-741.test.mjs',
    'reading-download-progress.test.mjs',
    'reading-exit-unstarted.test.mjs',
    'reading-fp16-747.test.mjs',
    'reading-ios-audio.test.mjs',
    'reading-line-coverage-804.test.mjs',
    'reading-line-edit-play-728.test.mjs',
    'reading-line-language-751.test.mjs',
    'reading-mic-gate.test.mjs',
    'reading-play-scroll-913.test.mjs',
    'reading-rating.test.mjs',
    'reading-recording-source.test.mjs',
    'reading-stt-recordings.test.mjs',
    'reading-stt-transcript.test.mjs',
    'reading-vad.test.mjs',
    'router-config.test.mjs',
    'scene-prompt-voice.test.mjs',
    'skeleton-hint.test.mjs',
    'small-ui-713.test.mjs',
    'spotlight-blur.test.mjs',
    'tab-back-title.test.mjs',
    'tab-bar-and-back.test.mjs',
    'tab-bar-space.test.mjs',
    'ui-fixes-1022.test.mjs',
    'upload-exit-events.test.mjs',
    'upload-stuck-734.test.mjs',
    'video-memory.test.mjs',
    'voice-label-742.test.mjs',
  ],
};

const ALLOWED = [
  { file: 'analytics-boundary.test.mjs', expires: '2027-06-30', reason: '분석 SDK 를 lib/analytics.ts 밖에서 부르지 않는지 모든 파일을 훑는 경계 규칙이다.' },
  { file: 'coverage-split.test.mjs', expires: '2027-06-30', reason: '소스 글을 읽지 않는다. package.json 만 읽고, "lib/a.ts" 같은 글자는 glob 판정 표본이다.' },
  { file: 'design-system.test.mjs', expires: '2027-06-30', reason: '토큰 밖 색을 모든 화면에서 세고 DESIGN.md 값과 대조하는 글자 규칙이다.' },
  { file: 'ios-swipe-back.test.mjs', expires: '2027-06-30', reason: '뒤로 가기를 막는 모든 화면이 iOS 밀어서 나가기를 정했는지 훑는 글자 규칙이다.' },
  { file: 'locale-keys-used.test.mjs', expires: '2027-06-30', reason: '앱 코드 전체에서 번역 키를 읽는 글자를 찾는다. 키를 읽는 자리를 모두 실행할 수 없다.' },
  { file: 'route-headers.test.mjs', expires: '2027-06-30', reason: '모든 라우트가 헤더를 정하는지 본다. 화면을 하나씩 렌더하지 않고 파일 목록으로 본다.' },
  { file: 'screen-reader-hidden.test.mjs', expires: '2027-06-30', reason: '스크린리더 숨김 속성 둘이 같은 태그에 붙었는지 모든 화면을 훑는 글자 규칙이다.' },
  ...LEGACY.files.map((file) => ({ file, expires: LEGACY.expires, reason: LEGACY.reason })),
];

export function readsSourceText(text) {
  return READS_FILE.test(text) && SOURCE_PATH.test(IMPORTS.reduce((rest, pattern) => rest.replace(pattern, ''), text));
}

const read = (file) => readFileSync(path.join(testsRoot, file), 'utf8');

test('테스트는 앱 소스를 글자로 읽어 맞추지 않는다', () => {
  const allowed = new Set(ALLOWED.map(({ file }) => file));
  const offenders = readdirSync(testsRoot, { recursive: true })
    .filter((file) => /\.test\.(?:mjs|tsx)$/.test(file) && file !== path.basename(import.meta.filename) && !allowed.has(file))
    .filter((file) => readsSourceText(read(file)))
    .sort();
  assert.deepEqual(
    offenders,
    [],
    '앱 소스(app·components·hooks·lib·constants·locales, .ts·.tsx, app.config.js, plugins)를 readFileSync 로 읽는 테스트다. '
      + '.ts 는 import 해 실행하고(예: tests/api-request.test.mjs), 화면·부품은 jest 로 렌더하고(예: tests/screens/line-new.test.tsx), '
      + '설정 플러그인은 require 해 부른다(예: tests/agp9-compat.test.mjs).',
  );
});

test('글자를 읽는 예외는 아직 필요하고 만료되지 않았다', () => {
  const today = new Date().toISOString().slice(0, 10);
  for (const { file, expires, reason } of ALLOWED) {
    assert.ok(reason, `${file} 의 까닭이 없다`);
    assert.ok(expires >= today, `${file} 의 예외가 ${expires} 에 만료됐다 — 실행하는 테스트로 바꾸거나 날짜를 미룬다`);
    assert.ok(readsSourceText(read(file)), `${file} 은 이제 소스 글을 읽지 않는다 — ALLOWED·LEGACY 에서 지운다`);
  }
});

test('소스 글 읽기를 알아본다', () => {
  assert.ok(readsSourceText("const read = (rel) => readFileSync(new URL(`../${rel}`, import.meta.url), 'utf8');\nread('app/(tabs)/index.tsx');"));
  assert.ok(readsSourceText("readFileSync(new URL('../hooks/use-reading-stt.ts', import.meta.url), 'utf8')"));
  assert.ok(readsSourceText("const DIRS = ['app', 'components'];\nreadFileSync(new URL(`${dir}/${f}`, root), 'utf8');"));
  assert.ok(readsSourceText("readFileSync(new URL('../app.config.js', import.meta.url), 'utf8')"));
  assert.ok(readsSourceText("readFileSync(path.join(appRoot, 'plugins/with-large-heap.js'), 'utf8')"));
  assert.ok(readsSourceText("require('fs').readFileSync(require('path').join(__dirname, '../../components/x.tsx'), 'utf8')"));
  assert.ok(!readsSourceText("readFileSync(new URL('../app.json', import.meta.url), 'utf8')"));
  assert.ok(!readsSourceText("readFileSync(new URL('../../api/spec/openapi.json', import.meta.url), 'utf8')"));
  assert.ok(!readsSourceText("import { x } from '../lib/x.ts';\nreadFileSync(new URL('./fixtures/a.json', import.meta.url));"));
  assert.ok(!readsSourceText("const { x } = await import('../lib/x.ts');\nreadFileSync(new URL('../app.json', import.meta.url));"));
  assert.ok(!readsSourceText("const configure = require('../app.config.js');\nreadFileSync(new URL('../app.json', import.meta.url));"));
  assert.ok(!readsSourceText("assert.ok(plugins.includes('./plugins/with-large-heap.js'));\nreadFileSync(new URL('../app.json', import.meta.url));"));
});

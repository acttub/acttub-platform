import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import test from 'node:test';

// 이벤트·화면·회원 번호는 lib/analytics.ts 한 곳에서 Firebase 와 PostHog 에 함께 보낸다. 화면이 SDK 나 PostHog 다리를
// 직접 부르면 한쪽에만 가거나 동의·운영 빌드 판정(lib/posthog.ts 의 decidePostHog)을 건너뛴다.
const appRoot = path.resolve(import.meta.dirname, '..');

// [이 글자를 쓸 수 있는 파일, 글자]
const OWNERS = [
  ['lib/analytics.ts', /(?:from|require\(|import\()\s*['"]@react-native-firebase\/analytics(?:\/[^'"]*)?['"]/],
  ['lib/posthog.ts', /(?:from|require\(|import\()\s*['"]posthog-react-native(?:\/[^'"]*)?['"]/],
  ['lib/analytics.ts', /\bpostHog\.(?:capture|screen|setUser)\s*\(/],
];

function sourceFiles(dir) {
  return readdirSync(path.join(appRoot, dir), { withFileTypes: true }).flatMap((entry) => {
    const rel = path.posix.join(dir, entry.name);
    if (entry.isDirectory()) return sourceFiles(rel);
    return /\.tsx?$/.test(entry.name) ? [rel] : [];
  });
}

export function strays(sources) {
  return Object.entries(sources).flatMap(([file, text]) =>
    OWNERS.filter(([owner, pattern]) => file !== owner && pattern.test(text)).map(([owner]) => `${file} (→ ${owner})`),
  );
}

test('계측 SDK 와 PostHog 이벤트 호출은 정해진 파일에만 있다', () => {
  const sources = Object.fromEntries(
    ['app', 'components', 'hooks', 'lib'].flatMap(sourceFiles).map((file) => [file, readFileSync(path.join(appRoot, file), 'utf8')]),
  );
  assert.deepEqual(
    strays(sources),
    [],
    '이벤트는 lib/analytics.ts 의 logEvent·logScreenView·setAnalyticsUserId 로 보낸다. SDK 를 직접 불러오거나 postHog.capture 를 부르지 않는다.',
  );
});

test('어긋난 자리를 알아본다', () => {
  assert.deepEqual(
    strays({
      'app/a.tsx': "import analytics from '@react-native-firebase/analytics';",
      'app/b.tsx': "postHog.capture('x');",
      'lib/c.ts': "const { PostHog } = require('posthog-react-native');",
      'lib/d.ts': "import { postHog } from '@/lib/posthog';\npostHog.touch(e);",
      'lib/e.ts': "import x from 'posthog-react-native-session-replay';",
      'lib/analytics.ts': "require('@react-native-firebase/analytics'); postHog.capture(name, params);",
    }),
    ['app/a.tsx (→ lib/analytics.ts)', 'app/b.tsx (→ lib/analytics.ts)', 'lib/c.ts (→ lib/posthog.ts)'],
  );
});

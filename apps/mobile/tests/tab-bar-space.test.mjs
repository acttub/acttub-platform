import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const read = (p) => readFileSync(new URL(`../${p}`, import.meta.url), 'utf8');
// 연습 탭(app/(tabs)/practice)은 리딩·코칭 쪽 화면을 그대로 그리므로 그 두 화면을 본다.
const TAB_SCREENS = [
  'app/(tabs)/index.tsx',
  // 연습 탭 한 페이지 — 코칭 구역(components/practice/coaching-pane)은 이 페이지 안에 들어가 따로 비우지 않는다.
  'components/practice/reading-pane.tsx',
  'app/(tabs)/challenges.tsx',
  'app/(tabs)/community.tsx',
  'app/(tabs)/profile.tsx',
  'app/(tabs)/history.tsx',
];

test('탭바는 화면 위에 떠 있어서 탭 화면은 탭바 높이(useTabBarSpace)만큼 아래를 비운다 — 숫자로 적지 않는다(10/22 피드백)', () => {
  const bar = read('components/ui/tab-bar.tsx');
  assert.match(bar, /export function useTabBarSpace\(\): number/);
  for (const file of TAB_SCREENS) {
    const src = read(file);
    assert.match(src, /useTabBarSpace\(\)|useTabFloatingAddBottom\(\)/, `${file} 이 탭바 높이를 쓴다`);
    assert.doesNotMatch(src, /paddingBottom: (1[0-4]\d|insets\.bottom \+ 1\d\d)\b/, `${file} 에 숫자로 적은 하단 여백이 없다`);
  }
});


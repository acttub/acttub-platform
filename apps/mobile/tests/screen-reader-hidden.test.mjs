import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import test from 'node:test';

// accessibilityElementsHidden 는 iOS 에서만 스크린리더(VoiceOver)에서 숨긴다. 안드로이드 TalkBack 은
// importantForAccessibility 를 본다. 한쪽만 붙여 안드로이드에서 숨지 않은 화면을 리뷰가 두 번 잡았다(#1046 로그인 진행 표시,
// #1054 녹화 화면 전환 버튼).

const root = new URL('../', import.meta.url);
const DIRS = ['app', 'components'];

// 줄 번호를 지키려고 주석을 같은 길이의 빈칸으로 바꾼다.
const stripComments = (src) => src.replace(/\/\*[\s\S]*?\*\/|(?<![:'"`])\/\/.*$/gm, (comment) => comment.replace(/[^\n]/g, ' '));

/** pos 가 든 JSX 여는 태그(`<Name` 부터 깊이 0 의 `>` 까지). */
function openingTag(src, pos) {
  const start = src.lastIndexOf('<', pos);
  let depth = 0;
  for (let i = pos; i < src.length; i++) {
    const c = src[i];
    if (c === '{') depth++;
    else if (c === '}') depth--;
    else if (c === '>' && depth === 0) return src.slice(start, i + 1);
  }
  return src.slice(start);
}

/** accessibilityElementsHidden 만 있고 importantForAccessibility 가 없는 태그의 줄 번호. */
function iosOnlyHidden(src) {
  const code = stripComments(src);
  return [...code.matchAll(/\baccessibilityElementsHidden\b/g)]
    .filter((match) => !/\bimportantForAccessibility=/.test(openingTag(code, match.index)))
    .map((match) => code.slice(0, match.index).split('\n').length);
}

const sources = DIRS.flatMap((dir) =>
  readdirSync(new URL(`${dir}/`, root), { recursive: true })
    .filter((f) => /\.tsx$/.test(f))
    .map((f) => [`${dir}/${f}`, readFileSync(new URL(`${dir}/${f}`, root), 'utf8')]),
);

test('스크린리더에서 숨기는 요소는 안드로이드에서도 숨긴다', () => {
  const problems = sources.flatMap(([file, src]) => iosOnlyHidden(src).map((line) => `${file}:${line}`));
  assert.deepEqual(
    problems,
    [],
    'accessibilityElementsHidden 는 iOS 만 본다. 같은 태그에 안드로이드 짝을 붙이세요:\n'
      + "  accessibilityElementsHidden={hidden} importantForAccessibility={hidden ? 'no-hide-descendants' : 'auto'}\n"
      + problems.join('\n'),
  );
});

test('숨김 속성을 찾고, 지난 실수를 잡는다', () => {
  assert.ok(sources.filter(([, src]) => /accessibilityElementsHidden/.test(src)).length >= 5, '숨김 속성을 거의 못 찾았다. 경로를 확인하세요.');
  // #1046 전 app/login.tsx 의 진행 표시.
  assert.deepEqual(
    iosOnlyHidden('<View style={[styles.progress, busy === null && styles.keepSpaceHidden]} accessibilityRole="progressbar" accessibilityElementsHidden={busy === null}>'),
    [1],
  );
  assert.deepEqual(
    iosOnlyHidden("<Pressable\n  onPress={() => open()}\n  accessibilityElementsHidden={hidden}\n  importantForAccessibility={hidden ? 'no-hide-descendants' : 'auto'}>"),
    [],
  );
});

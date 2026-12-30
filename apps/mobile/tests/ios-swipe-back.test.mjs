import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import test from 'node:test';

// 뒤로 가기를 막는 화면(usePreventRemove·useWaitExit)이 iOS 밀어서 나가기를 정해 두었는지 본다.
// iOS 네이티브 스택의 밀어서 나가기는 막기를 무시하거나, 움직이다 취소된 뒤 다시 이동해 아래 화면이 비친다(SOMA-966).
// 그래서 막는 조건이 iOS 에서도 참이 될 수 있으면 같은 조건으로 gestureEnabled 를 끈다. 아니면 조건에서 iOS 를 뺀다.
// 이 둘을 빠뜨린 화면을 고친 PR 이 셋이었다(#1251·#1257·#1307).

const root = new URL('../', import.meta.url);
const DIRS = ['app', 'components', 'hooks'];
// 훅 자신은 막는 조건을 부르는 화면에서 받는다. 부르는 화면을 본다.
const SKIP = new Set(['hooks/use-wait-exit.ts']);
const CALL = /\b(usePreventRemove|useWaitExit)\(/g;
const GESTURE = /\bgestureEnabled:\s*([^,}]+)/g;
const IOS_EXCLUDED = /Platform\.OS\s*(?:!==\s*['"]ios['"]|===\s*['"]android['"])/;
const NOT_NAMES = new Set(['null', 'undefined', 'true', 'false', 'typeof', 'void']);

const stripComments = (src) => src.replace(/\/\*[\s\S]*?\*\/|(?<![:'"`])\/\/.*$/gm, '');

/** 여는 괄호 바로 뒤부터 첫 인자(깊이 0 의 쉼표나 닫는 괄호 앞)까지. */
function firstArgument(src, start) {
  let depth = 0;
  let quote = null;
  for (let i = start; i < src.length; i++) {
    const c = src[i];
    if (quote) {
      if (c === '\\') i++;
      else if (c === quote) quote = null;
      continue;
    }
    if (c === "'" || c === '"' || c === '`') quote = c;
    else if ('([{'.includes(c)) depth++;
    else if (')]}'.includes(c)) {
      if (depth === 0) return src.slice(start, i);
      depth--;
    } else if (c === ',' && depth === 0) return src.slice(start, i);
  }
  return src.slice(start);
}

/** 식 안의 맨 앞 이름(점 뒤 속성 이름과 글자 값은 뺀다). */
function names(expression) {
  const bare = expression.replace(/'[^']*'|"[^"]*"|`[^`]*`/g, "''");
  return new Set(
    [...bare.matchAll(/(?<![\w$.])[A-Za-z_$][\w$]*/g)].map(([name]) => name).filter((name) => !NOT_NAMES.has(name)),
  );
}

/** 파일 하나에서 iOS 밀어서 나가기를 정하지 않은 막기 호출. */
function unguardedBlocks(src) {
  const code = stripComments(src);
  const gestureNames = new Set([...code.matchAll(GESTURE)].flatMap(([, expression]) => [...names(expression)]));
  const problems = [];
  for (const match of code.matchAll(CALL)) {
    const condition = firstArgument(code, match.index + match[0].length).trim();
    if (IOS_EXCLUDED.test(condition)) continue;
    const uncovered = [...names(condition)].filter((name) => !gestureNames.has(name));
    if (uncovered.length) problems.push(`${match[1]}(${condition}) — gestureEnabled 가 보지 않는 값: ${uncovered.join(', ')}`);
  }
  return problems;
}

const sources = DIRS.flatMap((dir) =>
  readdirSync(new URL(`${dir}/`, root), { recursive: true })
    .filter((f) => /\.tsx?$/.test(f))
    .map((f) => `${dir}/${f}`)
    .filter((file) => !SKIP.has(file))
    .map((file) => [file, readFileSync(new URL(file, root), 'utf8')]),
);

test('뒤로 막는 화면은 iOS 밀어서 나가기를 같은 조건으로 끄거나 막기에서 iOS 를 뺀다', () => {
  const problems = sources.flatMap(([file, src]) => unguardedBlocks(src).map((problem) => `${file}: ${problem}`));
  assert.deepEqual(
    problems,
    [],
    'iOS 밀어서 나가기는 usePreventRemove 로 막히지 않는다(SOMA-966). 둘 중 하나로 고치세요.\n'
      + '- 막는 동안 밀기를 끈다: <Stack.Screen options={{ gestureEnabled: !<막는 조건> }} /> (app/upload.tsx)\n'
      + "- iOS 는 막지 않고 내려가게 둔다: 조건에 && Platform.OS !== 'ios' 를 붙이고, 떠날 때 할 일은 화면 정리(effect cleanup)에서 한다 (app/reading/play.tsx)\n"
      + problems.join('\n'),
  );
});

/** 안드로이드 뒤로 키만 듣고 버릴지 묻는 화면 — 머리 뒤로 버튼과 iOS 밀기는 묻지 않고 지나간다. */
const asksOnlyOnBackKey = (src) => {
  const code = stripComments(src);
  return code.includes('hardwareBackPress') && /\bconfirm\(/.test(code);
};

test('쓰던 내용을 버릴지 묻는 화면은 뒤로 키만 듣지 않고 useDiscardGuard 를 쓴다', () => {
  const problems = sources.filter(([, src]) => asksOnlyOnBackKey(src)).map(([file]) => file);
  assert.deepEqual(problems, [], `iOS 밀기로 나가면 쓰던 내용이 사라진다. hooks/use-discard-guard.ts 로 바꾸세요: ${problems.join(', ')}`);
  assert.equal(asksOnlyOnBackKey("BackHandler.addEventListener('hardwareBackPress', () => { void confirm({}); return true; });"), true);
});

test('막기 호출을 찾고, 지난 실수를 잡는다', () => {
  assert.ok(sources.filter(([, src]) => /\b(usePreventRemove|useWaitExit)\(/.test(src)).length >= 5, '막기 호출을 거의 못 찾았다. 경로나 정규식을 확인하세요.');
  // #1307 전 app/upload.tsx: 막기만 하고 밀기는 켜 둠.
  assert.deepEqual(unguardedBlocks('usePreventRemove(!leaving && (waitPanel || backStep !== null), () => {});'), [
    'usePreventRemove(!leaving && (waitPanel || backStep !== null)) — gestureEnabled 가 보지 않는 값: leaving, waitPanel, backStep',
  ]);
  // #1307 전 app/reading/new.tsx: 밀기를 끄는 조건이 막는 조건보다 좁음.
  assert.equal(
    unguardedBlocks("usePreventRemove(working || pasteDirty, () => {});\n<Stack.Screen options={{ gestureEnabled: !working }} />").length,
    1,
  );
  assert.deepEqual(unguardedBlocks("useWaitExit(phase === 'making' && Platform.OS !== 'ios', '/x');"), []);
  assert.deepEqual(
    unguardedBlocks("useWaitExit(step === 'generating', '/x');\n<Stack.Screen options={{ gestureEnabled: step !== 'generating' }} />"),
    [],
  );
});

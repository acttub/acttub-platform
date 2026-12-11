import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import test from 'node:test';

const root = new URL('../', import.meta.url);
const read = (p) => readFileSync(new URL(p, root), 'utf8');

// 지금 토큰 밖에 있는 곳의 파일별 개수. 새 어긋남만 막는다. 개수가 줄면 함께 낮춘다.
const HEX_ALLOWED = {
  'app/(tabs)/index.tsx': 3,
  'components/practice/reading-pane.tsx': 1,
  'app/challenge-play.tsx': 2,
  'app/login.tsx': 11,
  'components/ad-slot.tsx': 1,
  'components/entry-share-sheet.tsx': 6,
  'components/home-plan-badge.tsx': 2,
  'components/launch-splash-screen.tsx': 8,
  'components/mic-button.tsx': 1,
  'components/practice-video-modal.tsx': 2,
  'components/settings-pro-card.tsx': 5,
  'components/streak-celebration-screen.tsx': 7,
  'components/ui/default-avatar.tsx': 10,
  'components/ui/tab-bar.tsx': 1,
};

const FONT_SIZE_ALLOWED = {
  'app/_layout.tsx': 1,
  'app/login.tsx': 1,
  'app/ui-preview.tsx': 5,
  'components/ad-slot.tsx': 2,
  'components/birth-wheel.tsx': 2,
  'components/launch-splash-screen.tsx': 1,
  'components/markdown.tsx': 5,
  'components/practice-chrome.tsx': 2,
  'components/practice-video-modal.tsx': 1,
  'components/streak-celebration-screen.tsx': 7,
  'components/ui/loading-text.tsx': 1,
  'components/ui/mascot-bubble.tsx': 3,
};

const SWITCH_ALLOWED = ['components/ui/list-rows.tsx'];

const stripComments = (src) => src.replace(/\/\*[\s\S]*?\*\/|(?<![:'"`])\/\/.*$/gm, '');

const sources = ['app', 'components'].flatMap((dir) =>
  readdirSync(new URL(`${dir}/`, root), { recursive: true })
    .filter((f) => /\.tsx?$/.test(f))
    .map((f) => [`${dir}/${f}`, stripComments(read(`${dir}/${f}`))]),
);

function countByFile(pattern) {
  const counts = {};
  for (const [file, src] of sources) {
    const n = src.match(pattern)?.length ?? 0;
    if (n) counts[file] = n;
  }
  return counts;
}

function assertAllowed(what, found, allowed) {
  const files = [...new Set([...Object.keys(found), ...Object.keys(allowed)])];
  const over = files.filter((f) => (found[f] ?? 0) > (allowed[f] ?? 0));
  const under = files.filter((f) => (found[f] ?? 0) < (allowed[f] ?? 0));
  const list = (fs) => fs.map((f) => `${f}: 허용 ${allowed[f] ?? 0}, 지금 ${found[f] ?? 0}`).join('\n');
  assert.equal(over.length, 0, `새 ${what}: constants/palette.ts·tokens.ts 토큰을 쓰세요.\n${list(over)}`);
  assert.equal(under.length, 0, `${what} 개수가 줄었습니다: tests/design-system.test.mjs 허용 목록도 줄이세요.\n${list(under)}`);
}

test('app·components 에 허용 목록 밖 hex 색이 없다', () => {
  assertAllowed('hex 색', countByFile(/#[0-9a-fA-F]{3,8}\b/g), HEX_ALLOWED);
});

test('app·components 에 허용 목록 밖 fontSize 숫자가 없다', () => {
  // type.body1.fontSize 처럼 토큰을 읽는 값은 세지 않는다.
  assertAllowed('fontSize 숫자', countByFile(/\bfontSize\s*[:=]\s*\{?[^,;\n}]*?(?<![\w.])\d/g), FONT_SIZE_ALLOWED);
});

test('react-native Switch 는 BlueSwitch 만 직접 쓴다', () => {
  const importsSwitch = /import\s*\{[^}]*\bSwitch\b[^}]*\}\s*from\s*['"]react-native['"]/;
  assert.deepEqual(
    sources.filter(([, src]) => importsSwitch.test(src)).map(([file]) => file),
    SWITCH_ALLOWED,
    '스위치는 components/ui/list-rows.tsx 의 BlueSwitch 를 쓰세요.',
  );
});

test('DESIGN.md 값이 palette·tokens·motion·부품 값과 같다', () => {
  const design = read('DESIGN.md');
  const kebab = (name) => name.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`);
  const block = (src, name) => src.match(new RegExp(`export const ${name} = \\{([^}]*)\\}`))[1];
  const pairs = (body) => [...body.matchAll(/([\w.]+|'[\d.]+'|[\d.]+):\s*(\d+)/g)].map(([, k, v]) => [k.replace(/'/g, ''), v]);
  const num = (v) => String(Number(v));
  const expected = [];

  for (const [, name, hex] of read('constants/palette.ts').matchAll(/^\s*(\w+): '(#[0-9A-Fa-f]+)'/gm)) {
    expected.push(`${kebab(name)}: "${hex}"`);
  }
  const tokens = read('constants/tokens.ts');
  for (const [, name, size, line, weight] of tokens.matchAll(
    /^\s*(\w+): \{ fontSize: (\d+), lineHeight: (\d+), fontWeight: '(\d+)' \}/gm,
  )) {
    expected.push(`${name}: { fontFamily: Pretendard, fontSize: ${size}px, lineHeight: ${line}px, fontWeight: ${weight} }`);
  }
  const px = (name) => pairs(block(tokens, name)).map(([k, v]) => `${k}: ${v}px`).join(', ');
  expected.push(`rounded: { ${px('radius')} }`, `spacing: { ${px('space')} }`);

  const shadow = tokens.match(/export const shadowOverlay = \{[\s\S]*?\n\}/)[0];
  const sv = (key) => shadow.match(new RegExp(`${key}: ([\\d.]+)`))[1];
  assert.match(shadow, /shadowColor: '#000000'/, '그림자 색이 바뀌면 DESIGN.md 의 rgba 도 고치세요.');
  expected.push(`shadow-overlay: "0 ${sv('height')}px ${sv('shadowRadius')}px rgba(0,0,0,${sv('shadowOpacity')})"`);

  const motionSrc = read('constants/motion.ts');
  for (const [k, v] of pairs(block(motionSrc, 'motion'))) expected.push(`${k}: { duration: ${v}ms }`);
  for (const [, name, args] of motionSrc.matchAll(/^\s*(\w+): Easing\.bezier\(([^)]*)\)/gm)) {
    expected.push(`ease-${name}: { timingFunction: "cubic-bezier(${args.split(',').map((x) => num(x.trim())).join(', ')})" }`);
  }

  // 부품: 앞부분 components 줄 전체를 부품 파일의 스타일에서 만든다.
  const spaceValue = Object.fromEntries(pairs(block(tokens, 'space')));
  const style = (src, key) => src.match(new RegExp(`^\\s*${key}: (\\{[^}]*\\}|type\\.\\w+)`, 'm'))[1];
  const pick = (body, re) => body.match(re)?.[1];
  const color = (body) => kebab(pick(body, /(?:color|backgroundColor): palette\.(\w+)/));
  const typeName = (body) => pick(body, /type\.(\w+)/);
  const buttons = read('components/ui/buttons.tsx');
  const base = buttons.match(/^\s*base: \{([\s\S]*?)\n\s*\}/m)[1];
  const sm = style(buttons, 'sm');
  const button = (height, rounded, bg, text, typo) =>
    `{ height: ${height}px, rounded: "{rounded.${rounded}}", backgroundColor: "{colors.${bg}}", textColor: "{colors.${text}}", typography: "{typography.${typo}}" }`;
  // 글자 단계는 큰 버튼만 label, 중간·작은 버튼은 labelSmall 이다(buttons.tsx 의 size 분기).
  assert.match(buttons, /size === 'lg' \? styles\.label : styles\.labelSmall/, '버튼 글자 단계 분기가 바뀌면 DESIGN.md 의 button-* typography 도 고치세요.');
  const large = [pick(base, /height: (\d+)/), pick(base, /borderRadius: radius\.(\w+)/), kebab(pick(style(buttons, 'primary'), /palette\.(\w+)/)), color(style(buttons, 'filledLabel')), typeName(style(buttons, 'label'))];
  expected.push(
    `button-large: ${button(...large)}`,
    `button-medium: ${button(pick(style(buttons, 'md'), /height: (\d+)/), ...large.slice(1, 4), typeName(style(buttons, 'labelSmall')))}`,
    `button-small: ${button(pick(sm, /height: (\d+)/), pick(sm, /borderRadius: radius\.(\w+)/), kebab(pick(sm, /backgroundColor: palette\.(\w+)/)), color(style(buttons, 'smLabel')), typeName(style(buttons, 'labelSmall')))}`,
  );
  const nav = read('components/ui/nav-header.tsx');
  expected.push(`nav-header: { height: ${pick(style(nav, 'row'), /height: (\d+)/)}px, typography: "{typography.${typeName(style(nav, 'title'))}}" }`);
  const select = read('components/ui/select-card.tsx');
  const card = select.match(/^\s*card: \{([\s\S]*?)\n\s*\}/m)[1];
  const on = select.match(/^\s*on: \{([\s\S]*?)\n\s*\}/m)[1];
  expected.push(
    `select-card: { rounded: "{rounded.${pick(card, /borderRadius: radius\.(\w+)/)}}", padding: ${spaceValue[pick(card, /padding: space\[([\d.]+)\]/)]}px, backgroundColor: "{colors.${kebab(pick(card, /backgroundColor: palette\.(\w+)/))}}", textColor: "{colors.${color(style(select, 'title'))}}" }`,
    `select-card-selected: { backgroundColor: "{colors.${kebab(pick(on, /backgroundColor: palette\.(\w+)/))}}", textColor: "{colors.${color(style(select, 'titleOn'))}}" }`,
  );

  assert.ok(expected.length >= 50, `읽은 값이 너무 적습니다(${expected.length}). 정규식을 확인하세요.`);
  const missing = expected.filter((line) => !design.includes(line));
  assert.deepEqual(missing, [], 'constants·부품 값이 바뀌면 DESIGN.md 앞부분도 같이 고치세요.');
});

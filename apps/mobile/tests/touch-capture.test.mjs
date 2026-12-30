import assert from 'node:assert/strict';
import test from 'node:test';

import { appText } from '../lib/app-text.ts';
import { tapFromTouch, textInside } from '../lib/touch-capture.ts';

// React 트리 흉내: node(props, ...children) 로 만들고 부모·형제를 잇는다.
function node(props, ...children) {
  const fiber = { memoizedProps: props, child: null, sibling: null, return: null };
  children.forEach((c, i) => {
    c.return = fiber;
    if (i === 0) fiber.child = c;
    else children[i - 1].sibling = c;
  });
  return fiber;
}
const press = () => {};
const touch = (target) => ({ _targetInst: target, nativeEvent: { pageX: 10, pageY: 20 } });

test('touch-capture: 버튼 안 글자를 누르면 버튼 글자를 이름으로 쓴다', () => {
  const label = node({ children: '확인' });
  // 아이콘 글꼴의 글자는 그대로 남긴다.
  node({ onPress: press }, node({}, node({ children: '\ue900' })), node({}, label));
  assert.deepEqual(tapFromTouch(touch(label)), { label: '\ue900 확인', source: 'text', x: 10, y: 20 });
});

test('touch-capture: 버튼 여백을 눌러도 안에 든 글자를 찾는다', () => {
  const pad = node({});
  const button = node({ onPress: press }, pad, node({ children: ['확', '인'] }));
  assert.equal(tapFromTouch(touch(pad)).label, '확인');
  assert.equal(textInside(button), '확인');
});

test('touch-capture: ph-label·접근성 이름이 글자보다 먼저고, 바깥 ph-label 은 구역으로 남긴다', () => {
  const icon = node({});
  node({ 'ph-label': 'home-cards' }, node({ onPress: press, accessibilityLabel: '친구 초대' }, icon));
  assert.deepEqual(tapFromTouch(touch(icon)), { label: '친구 초대', source: 'accessibilityLabel', area: 'home-cards', x: 10, y: 20 });

  const inner = node({ children: '보기' });
  node({ onPress: press, 'ph-label': 'reading-open' }, inner);
  assert.equal(tapFromTouch(touch(inner)).source, 'ph-label');
  assert.equal(tapFromTouch(touch(inner)).label, 'reading-open');
});

test('touch-capture: 누를 수 없는 자리와 ph-no-capture 안은 기록하지 않는다', () => {
  const bg = node({});
  node({}, bg);
  assert.equal(tapFromTouch(touch(bg)), null);

  const secret = node({ children: '비밀' });
  node({ 'ph-no-capture': true }, node({ onPress: press }, secret));
  assert.equal(tapFromTouch(touch(secret)), null);
  assert.equal(tapFromTouch({}), null);
});

test('touch-capture: 이름은 80자에서 자르고, 이름이 없으면 빈 이름으로 남긴다', () => {
  const long = node({});
  node({ onPress: press, 'ph-label': 'a'.repeat(200) }, long);
  assert.equal(tapFromTouch(touch(long)).label.length, 80);

  const empty = node({ onLongPress: press });
  assert.deepEqual(tapFromTouch(touch(empty)), { label: '', source: 'none', x: 10, y: 20 });
});

test('touch-capture: 이벤트에 인스턴스가 없으면 대상 노드의 React 내부 키에서 찾는다', () => {
  const label = node({ children: '확인' });
  node({ onPress: press }, label);
  const target = { ['__reactFiber$abc']: label };
  assert.equal(tapFromTouch({ target }).label, '확인');
});

test('touch-capture: 사람이 쓴 글은 어느 자리에 있든 이름으로 보내지 않는다', () => {
  const line = node({ children: '햄릿, 오늘 밤엔 우리 집으로 와요.' });
  node({ onPress: press }, node({}, node({ children: '오필리어' })), line);
  assert.deepEqual(tapFromTouch(touch(line)), { label: '', source: 'none', x: 10, y: 20 });

  // 접근성 이름에 담긴 글도 같다. 앱 문구가 함께 있으면 그것만 남긴다.
  const row = node({ children: '확인' });
  node({ onPress: press, accessibilityLabel: '오늘 연습한 내 독백 메모' }, node({ children: '내 독백 메모' }), row);
  assert.deepEqual(tapFromTouch(touch(row)), { label: '확인', source: 'text', x: 10, y: 20 });

  // 사람이 쓴 글이 든 자리도 ph-label 을 붙이면 누름을 이름으로 센다.
  const named = node({ children: '햄릿, 오늘 밤엔 우리 집으로 와요.' });
  node({ onPress: press, 'ph-label': 'reading_full_line' }, named);
  assert.equal(tapFromTouch(touch(named)).label, 'reading_full_line');
});

test('touch-capture: 값을 끼운 앱 문구는 끼운 값 없이 문구의 모양만 준다', () => {
  assert.equal(appText('내 초대 코드 AB12CD'), '내 초대 코드 {{code}}');
  assert.equal(appText('내 초대\n코드  AB12CD'), '내 초대 코드 {{code}}');
  assert.equal(appText('김배우'), null);
  assert.equal(appText(''), null);
  assert.equal(appText('확인 '.repeat(100)), null);
});

import { render, screen } from '@testing-library/react-native';

import { Markdown } from '@/components/markdown';

type Node = { children?: (Node | string)[] } | string | null;
const words = (node: Node): string =>
  node === null ? '' : typeof node === 'string' ? node : (node.children ?? []).map((child) => words(child)).join('');

// 지난 동의 내역에서 여는 예전 처리방침에는 표가 있다.
test('예전 동의 문서의 표는 한 행씩 한 줄로 펴고 파이프 글자를 남기지 않는다', async () => {
  await render(<Markdown source={'| 받는 곳 | 하는 일 |\n| --- | --- |\n| 구글 | **영상** 분석 |'} />);
  const [box] = screen.container.queryAll((node) => node.props.style?.gap === 4);
  expect(box.children.map((row) => words(row as Node))).toEqual(['받는 곳 · 하는 일', '구글 · 영상 분석']);
});

test('번호 목록은 원문에 적힌 번호로 보인다', async () => {
  await render(<Markdown source={'2. 둘\n   - 하위\n5. 다섯'} />);
  expect(screen.getByText('2.')).toBeTruthy();
  expect(screen.getByText('5.')).toBeTruthy();
  expect(screen.getByText('하위')).toBeTruthy();
});

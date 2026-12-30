/**
 * 동의 문서(약관·개인정보 처리방침)에 쓰는 최소 마크다운 파서. 웹과 앱이 함께 쓴다.
 *
 * 문서가 쓰는 문법이 좁아 외부 라이브러리를 들이지 않고 필요한 문법만 푼다. 그리는 일은 각 앱이 한다.
 *
 * 지원: 제목(#~###) · 목록(-, *, 1.)과 그 하위 목록 · 인용(>) · 구분선(---) · 표 · 문단,
 *       인라인은 **굵게** · *기울임* · `코드` · [링크](url)
 */

export type MarkdownSpan = {
  text: string;
  bold?: boolean;
  italic?: boolean;
  code?: boolean;
  href?: string;
};

type MarkdownListItem = {
  spans: MarkdownSpan[];
  /** 원문에 적힌 번호. 약관은 「제3항」처럼 번호로 다른 항을 가리키므로 다시 세지 않는다. 순서 없는 목록이면 null. */
  number: number | null;
  /** 이 항목에 딸린 하위 목록. 없으면 빈 배열. */
  children: MarkdownBlock[];
};

export type MarkdownBlock =
  | { type: 'heading'; depth: 1 | 2 | 3; spans: MarkdownSpan[] }
  | { type: 'paragraph'; spans: MarkdownSpan[] }
  | { type: 'quote'; spans: MarkdownSpan[] }
  | { type: 'list'; ordered: boolean; items: MarkdownListItem[] }
  | { type: 'table'; header: MarkdownSpan[][]; rows: MarkdownSpan[][][] }
  | { type: 'rule' };

const INLINE = /(\*\*|__)(.+?)\1|(\*|_)(?!\s)(.+?)\3|`([^`]+)`|\[([^\]]+)\]\(([^)\s]+)\)/g;
const HEADING = /^(#{1,3})\s+(.*)$/;
const LIST_ITEM = /^(?:[-*+]|(\d+)[.)])\s+(.*)$/;
const QUOTE = /^>\s?(.*)$/;
const RULE = /^(?:-{3,}|\*{3,}|_{3,})$/;
const TABLE_ROW = /^\|(.*)\|$/;
/** 표의 두 번째 줄(`| --- | :--: |`). 이 줄이 있어야 앞줄을 머리글로 인정한다. */
const TABLE_DIVIDER = /^\|(?:\s*:?-+:?\s*\|)+$/;

/** 인라인 마크업을 스팬 배열로 쪼갠다. 중첩(**_굵고 기울임_**)은 지원하지 않는다. */
export function parseInline(text: string): MarkdownSpan[] {
  const spans: MarkdownSpan[] = [];
  let last = 0;
  for (const match of text.matchAll(INLINE)) {
    const [whole, , bold, , italic, code, label, href] = match;
    if (match.index > last) spans.push({ text: text.slice(last, match.index) });
    if (bold) spans.push({ text: bold, bold: true });
    else if (italic) spans.push({ text: italic, italic: true });
    else if (code) spans.push({ text: code, code: true });
    else spans.push({ text: label, href });
    last = match.index + whole.length;
  }
  if (last === 0 || last < text.length) spans.push({ text: text.slice(last) });
  return spans;
}

/** `| a | b |` 한 줄을 칸으로 쪼갠다. 양끝 파이프는 버린다. */
function tableCells(row: string): MarkdownSpan[][] {
  return row.slice(1, -1).split('|').map((cell) => parseInline(cell.trim()));
}

/** 줄 앞 공백의 폭. 목록 깊이를 잴 때만 쓴다. 탭은 4칸으로 센다. */
function indentWidth(line: string): number {
  return line.replace(/\t/g, '    ').search(/[^ ]|$/);
}

// 아래의 take 로 시작하는 함수는 읽은 줄을 `lines` 앞에서 덜어 낸다.

/** 조건에 맞는 줄을 이어서 꺼낸다. 양끝 공백은 뗀다. */
function takeWhile(lines: string[], fits: (line: string) => boolean): string[] {
  const end = lines.findIndex((line) => !fits(line.trim()));
  return lines.splice(0, end < 0 ? lines.length : end).map((line) => line.trim());
}

/** 같은 깊이의 목록 항목을 이어서 꺼낸다. 더 깊이 들여쓴 목록은 그 항목의 하위 목록이 된다. 빈 줄이나 다른 종류의 줄에서 끝난다. */
function takeList(lines: string[]): MarkdownBlock | null {
  const first = LIST_ITEM.exec(lines[0].trim());
  if (!first) return null;
  const depth = indentWidth(lines[0]);
  const ordered = first[1] !== undefined;
  const items: MarkdownListItem[] = [];
  while (lines.length > 0 && indentWidth(lines[0]) === depth) {
    const item = LIST_ITEM.exec(lines[0].trim());
    if (!item || (item[1] !== undefined) !== ordered) break;
    lines.shift();
    const children: MarkdownBlock[] = [];
    while (lines.length > 0 && indentWidth(lines[0]) > depth) {
      const nested = takeList(lines);
      if (!nested) break;
      children.push(nested);
    }
    items.push({ spans: parseInline(item[2]), number: ordered ? Number(item[1]) : null, children });
  }
  return { type: 'list', ordered, items };
}

/** 맨 앞줄에서 시작하는 블록을 꺼낸다. 문단이나 빈 줄이면 그대로 두고 null. */
function takeBlock(lines: string[]): MarkdownBlock | null {
  const line = lines[0].trim();
  if (RULE.test(line)) {
    lines.shift();
    return { type: 'rule' };
  }
  const heading = HEADING.exec(line);
  if (heading) {
    lines.shift();
    return { type: 'heading', depth: heading[1].length as 1 | 2 | 3, spans: parseInline(heading[2]) };
  }
  // 머리글 줄만으로는 표인지 알 수 없어 바로 다음 줄의 구분선까지 본다.
  if (TABLE_ROW.test(line) && TABLE_DIVIDER.test(lines[1]?.trim() ?? '')) {
    lines.splice(0, 2);
    const rows = takeWhile(lines, (row) => TABLE_ROW.test(row) && !TABLE_DIVIDER.test(row));
    return { type: 'table', header: tableCells(line), rows: rows.map(tableCells) };
  }
  if (QUOTE.test(line)) {
    const quoted = takeWhile(lines, (next) => QUOTE.test(next)).map((next) => next.replace(QUOTE, '$1'));
    return { type: 'quote', spans: parseInline(quoted.join(' ').trim()) };
  }
  return takeList(lines);
}

/** 마크다운 원문을 블록 배열로 만든다. 빈 입력이면 빈 배열. */
export function parseMarkdown(source: string): MarkdownBlock[] {
  // 끝에 빈 줄을 하나 붙여 마지막 문단도 빈 줄을 만났을 때처럼 닫는다.
  const lines = [...(source ?? '').replace(/\r\n?/g, '\n').split('\n'), ''];
  const blocks: MarkdownBlock[] = [];
  let paragraph: string[] = [];
  while (lines.length > 0) {
    const block = takeBlock(lines);
    const text = block ? '' : lines.shift()!.trim();
    if (text) {
      paragraph.push(text);
      continue;
    }
    if (paragraph.length > 0) blocks.push({ type: 'paragraph', spans: parseInline(paragraph.join(' ')) });
    paragraph = [];
    if (block) blocks.push(block);
  }
  return blocks;
}

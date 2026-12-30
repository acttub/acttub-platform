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

export type MarkdownListItem = {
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

const HEADING = /^(#{1,3})\s+(.*)$/;
const BULLET = /^[-*+]\s+(.*)$/;
const ORDERED = /^(\d+)[.)]\s+(.*)$/;
const QUOTE = /^>\s?(.*)$/;
const RULE = /^\s*(?:-{3,}|\*{3,}|_{3,})\s*$/;
const TABLE_ROW = /^\|(.*)\|$/;
/** 표의 두 번째 줄(`| --- | :--: |`). 이 줄이 있어야 앞줄을 머리글로 인정한다. */
const TABLE_DIVIDER = /^\|(?:\s*:?-+:?\s*\|)+$/;

/** 인라인 마크업을 스팬 배열로 쪼갠다. 중첩(**_굵고 기울임_**)은 지원하지 않는다. */
export function parseInline(text: string): MarkdownSpan[] {
  const spans: MarkdownSpan[] = [];
  const pattern = /(\*\*|__)(.+?)\1|(\*|_)(?!\s)(.+?)\3|`([^`]+)`|\[([^\]]+)\]\(([^)\s]+)\)/g;
  let last = 0;
  let match: RegExpExecArray | null;

  const push = (span: MarkdownSpan) => {
    if (!span.text) return;
    spans.push(span);
  };

  while ((match = pattern.exec(text)) !== null) {
    if (match.index > last) push({ text: text.slice(last, match.index) });
    if (match[2] !== undefined) push({ text: match[2], bold: true });
    else if (match[4] !== undefined) push({ text: match[4], italic: true });
    else if (match[5] !== undefined) push({ text: match[5], code: true });
    else if (match[6] !== undefined) push({ text: match[6], href: match[7] });
    last = match.index + match[0].length;
  }
  if (last < text.length) push({ text: text.slice(last) });
  return spans.length > 0 ? spans : [{ text }];
}

/** 줄 앞 공백의 폭. 목록 깊이를 잴 때만 쓴다. 탭은 4칸으로 센다. */
function indentWidth(line: string): number {
  return (/^[ \t]*/.exec(line)?.[0] ?? '').replace(/\t/g, '    ').length;
}

type ListMarker = { number: number | null; content: string };

/** 목록 항목이면 번호와 내용을, 아니면 null. 구분선(---)은 목록으로 보지 않는다. */
function listMarker(line: string): ListMarker | null {
  const trimmed = line.trim();
  if (RULE.test(trimmed)) return null;
  const bullet = BULLET.exec(trimmed);
  if (bullet) return { number: null, content: bullet[1] };
  const ordered = ORDERED.exec(trimmed);
  return ordered ? { number: Number(ordered[1]), content: ordered[2] } : null;
}

/** `| a | b |` 한 줄을 칸으로 쪼갠다. 양끝 파이프는 버린다. */
function parseTableRow(line: string): MarkdownSpan[][] {
  return line
    .replace(/^\|/, '')
    .replace(/\|$/, '')
    .split('|')
    .map((cell) => parseInline(cell.trim()));
}

/** 같은 깊이의 목록 항목을 이어서 모은다. 더 깊이 들여쓴 줄은 그 항목의 하위 목록이 된다. 빈 줄이나 다른 종류의 줄에서 끝난다. */
function collectList(lines: string[], start: number, first: ListMarker): { block: MarkdownBlock; next: number } {
  const depth = indentWidth(lines[start]);
  const ordered = first.number !== null;
  const items: MarkdownListItem[] = [];
  let index = start;
  while (index < lines.length && indentWidth(lines[index]) === depth) {
    const marker = listMarker(lines[index]);
    if (!marker || (marker.number !== null) !== ordered) break;
    index += 1;
    const children: MarkdownBlock[] = [];
    while (index < lines.length && indentWidth(lines[index]) > depth) {
      const child = listMarker(lines[index]);
      if (!child) break;
      const nested = collectList(lines, index, child);
      children.push(nested.block);
      index = nested.next;
    }
    items.push({ spans: parseInline(marker.content.trim()), number: marker.number, children });
  }
  return { block: { type: 'list', ordered, items }, next: index };
}

/** 마크다운 원문을 블록 배열로 만든다. 빈 입력이면 빈 배열. */
export function parseMarkdown(source: string): MarkdownBlock[] {
  const blocks: MarkdownBlock[] = [];
  const lines = (source ?? '').replace(/\r\n?/g, '\n').split('\n');

  let paragraph: string[] = [];
  const flushParagraph = () => {
    if (paragraph.length === 0) return;
    blocks.push({ type: 'paragraph', spans: parseInline(paragraph.join(' ').trim()) });
    paragraph = [];
  };

  let index = 0;
  while (index < lines.length) {
    const line = lines[index];
    const trimmed = line.trim();

    if (trimmed === '') {
      flushParagraph();
      index += 1;
      continue;
    }

    if (RULE.test(trimmed)) {
      flushParagraph();
      blocks.push({ type: 'rule' });
      index += 1;
      continue;
    }

    const heading = HEADING.exec(trimmed);
    if (heading) {
      flushParagraph();
      blocks.push({
        type: 'heading',
        depth: heading[1].length as 1 | 2 | 3,
        spans: parseInline(heading[2].trim()),
      });
      index += 1;
      continue;
    }

    // 머리글 줄만으로는 표인지 알 수 없어 바로 다음 줄의 구분선까지 본다.
    if (TABLE_ROW.test(trimmed) && TABLE_DIVIDER.test(lines[index + 1]?.trim() ?? '')) {
      flushParagraph();
      const rows: MarkdownSpan[][][] = [];
      index += 2;
      while (index < lines.length) {
        const row = lines[index].trim();
        if (!TABLE_ROW.test(row) || TABLE_DIVIDER.test(row)) break;
        rows.push(parseTableRow(row));
        index += 1;
      }
      blocks.push({ type: 'table', header: parseTableRow(trimmed), rows });
      continue;
    }

    const quote = QUOTE.exec(trimmed);
    if (quote) {
      flushParagraph();
      const quoted: string[] = [quote[1]];
      index += 1;
      while (index < lines.length) {
        const next = QUOTE.exec(lines[index].trim());
        if (!next) break;
        quoted.push(next[1]);
        index += 1;
      }
      blocks.push({ type: 'quote', spans: parseInline(quoted.join(' ').trim()) });
      continue;
    }

    const marker = listMarker(line);
    if (marker) {
      flushParagraph();
      const list = collectList(lines, index, marker);
      blocks.push(list.block);
      index = list.next;
      continue;
    }

    paragraph.push(trimmed);
    index += 1;
  }

  flushParagraph();
  return blocks;
}

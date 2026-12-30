import en from '../locales/en.ts';
import ko from '../locales/ko.ts';

/**
 * 화면의 글자가 앱 문구인지 가린다. 누름 기록(touch-capture)이 이름으로 내보내도 되는 글자를 이것으로 정한다 —
 * 대본·메시지·이름처럼 사람이 쓴 글이나 서버가 준 글은 앱 문구에 없어 기기 밖으로 나가지 않는다.
 */
const MAX_LENGTH = 200;
const clean = (text: string) => text.replace(/\s+/g, ' ').trim();

type Table = { exact: Set<string>; templates: { shape: RegExp; name: string }[] };
let table: Table | null = null;

function collect(node: unknown, into: Table): void {
  if (node && typeof node === 'object') return Object.values(node).forEach((child) => collect(child, into));
  if (typeof node !== 'string') return;
  const name = clean(node);
  if (!name.includes('{{')) {
    into.exact.add(name);
    return;
  }
  const fixed = name.split(/\{\{\w+\}\}/);
  // 끼운 값만 있는 문구(「{{name}}」)는 아무 글이나 맞아 이름이 되지 못한다.
  if (!/[\p{L}]/u.test(fixed.join(''))) return;
  into.templates.push({ shape: new RegExp(`^${fixed.map((s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('.+?')}$`), name });
}

/** 앱 문구면 그 문구를, 값을 끼운 문구면 끼우기 전 모양(「{{name}}님」)을 준다. 앱 문구가 아니면 null. */
export function appText(raw: string): string | null {
  const text = clean(raw);
  if (!text || text.length > MAX_LENGTH) return null;
  if (!table) {
    table = { exact: new Set(), templates: [] };
    collect([ko, en], table);
  }
  if (table.exact.has(text)) return text;
  return table.templates.find((template) => template.shape.test(text))?.name ?? null;
}

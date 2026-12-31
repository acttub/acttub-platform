import { formatClipDuration } from '../archive-format.ts';
import type { Filled, Schema } from '@/lib/api/schema';
import { formatKoreanDate } from '../format.ts';
import { translate } from '../i18n.ts';
import { optionalPracticeRead } from './optional-read.ts';

/**
 * 배우 일지(practice.journal, SOMA-720) — 요약형 완성 일지를 보이고 고치는 규칙. 새 일지를 만드는 화면은 없다.
 *
 * pen ⑧ 「배우 일지(노트) · 완성 (요약형)」(On3qF), 「배우 일지 · 편집」(s8Reko).
 * 10/19 채택안(요약형): 위 상자에 오늘의 후기·느낌 태그·아직 모르는 것 N개, 그 아래 다음에 해 볼 것, 나머지는 한 줄 미리보기 목록.
 * 빈 칸은 목록에서 빠진다. 배우의 답은 고치지 않고 그대로 보인다(「없어요」·「아직 안 정했어요」는 숨긴다).
 */

export type JournalAnswers = Filled<Schema<'JournalAnswers'>>;
type JournalFeeling = JournalAnswers['feeling'];
type JournalUnknown = JournalAnswers['unknown'];

export type JournalUpdateBody = Schema<'JournalUpdateRequest'>;
type JournalLines = Pick<JournalUpdateBody, 'practice' | 'character' | 'feedback'>;

/** GET·PUT /v2/practices/{id}/journal 의 응답. 줄의 모양은 고쳐 보낼 때와 같다. */
export type PracticeJournal = Filled<Omit<Schema<'PracticeJournal'>, keyof JournalLines> & JournalLines>;

const FEELING_KEYS = ['easy', 'nervous', 'awkward', 'unsure'] as const;

/** 느낌 칩 키(easy)를 보이는 말(편했어요)로. 서버에는 키 그대로 저장하고 보일 때만 바꾼다. 키가 아니면 적힌 대로 둔다. */
function feelingLabel(choice: string | null | undefined): string | null {
  const value = choice?.trim();
  if (!value) return null;
  return (FEELING_KEYS as readonly string[]).includes(value) ? translate(`journal.feeling.${value}`) : value;
}

// ---- 완성 일지(요약형) ----

export type JournalRowKey = keyof JournalLines | 'feeling' | 'unknown';

/** 목록 한 줄. `lines` 는 펼쳤을 때·편집할 때의 줄들이고, `preview` 는 접힌 한 줄 미리보기다. */
export type JournalRow = { key: JournalRowKey; label: string; preview: string; lines: JournalRowLine[] };
export type JournalRowLine = { id: string; text: string; prefix?: string; at?: number | null };

export type JournalSummary = {
  review: string | null;
  feelingTag: string | null;
  unknownCount: number;
  next: string | null;
  rows: JournalRow[];
};

export const PREVIEW_CHARS = 14;

/** 접힌 줄 미리보기 — 앞 글자 몇 개 뒤에 말줄임(pen 「▶ 0:31 · 「잘 지내」…」). */
export function preview(text: string, max: number = PREVIEW_CHARS): string {
  const chars = [...text.trim()];
  return chars.length > max ? `${chars.slice(0, max).join('')}…` : chars.join('');
}

/** 영상 시간 「▶ 0:31」. */
export function timeLabel(seconds: number): string {
  return `▶ ${formatClipDuration(Math.max(0, Math.floor(seconds)))}`;
}

export function feelingText(feeling: JournalFeeling): string | null {
  if (!feeling) return null;
  const parts = [feelingLabel(feeling.choice), feeling.text?.trim()].filter((part): part is string => !!part);
  return parts.length ? parts.join(' · ') : null;
}

export function unknownText(unknown: JournalUnknown): string | null {
  return unknown?.text?.trim() || null;
}

/** 「다음에 해 볼 것」 — 질문 3에 직접 쓴 글. 「아직 안 정했어요」만 골랐거나 건너뛰었으면 null. 홈 숙제도 이 값을 먼저 쓴다. */
export function journalNext(journal: Pick<PracticeJournal, 'answers'> | null | undefined): string | null {
  return journal?.answers.next?.text?.trim() || null;
}

/**
 * 요약형 완성 일지의 모양. 목록 순서는 pen 그대로(액티가 본 장면 → 오늘 한 연습 → 해 보니 → 장면과 인물 → 아직 모르는 것)이고,
 * 인물 이해하기는 「인물 카드가 맨 위」(pen ⓒ3 메모)라 장면과 인물을 맨 위로 올린다. 빈 칸은 뺀다.
 */
export function journalSummary(journal: PracticeJournal): JournalSummary {
  const { answers } = journal;
  const rows: JournalRow[] = [];
  function addRow(key: JournalRowKey, lines: JournalRowLine[], max = PREVIEW_CHARS) {
    const first = lines[0];
    if (!first) return;
    const text = key === 'feedback' && first.prefix ? `${first.prefix} · ${first.text}` : first.text;
    const row = { key, label: translate(`journal.row.${key}`), preview: preview(text, max), lines };
    if (key === 'character' && journal.purpose === 'character') rows.unshift(row);
    else rows.push(row);
  }

  const hasText = (line: { text: string }) => line.text.trim();
  addRow('feedback', journal.feedback.filter(hasText).map(({ text, at }, i) => ({
    id: `feedback-${i}`, text, at, prefix: at != null ? timeLabel(at) : undefined,
  })), 20);
  addRow('practice', journal.practice.filter(hasText).map(({ text }, i) => ({ id: `practice-${i}`, text })));
  const feeling = feelingText(answers.feeling);
  if (feeling) addRow('feeling', [{ id: 'feeling', text: feeling }], 18);
  addRow('character', journal.character.filter(hasText).map(({ text, aspect }, i) => ({
    id: `character-${i}`, text, prefix: aspectLabel(aspect),
  })));
  const unknown = unknownText(answers.unknown);
  if (unknown) addRow('unknown', [{ id: 'unknown', text: unknown }]);
  return {
    review: answers.review?.trim() || null,
    feelingTag: feelingLabel(answers.feeling?.choice),
    unknownCount: unknown ? 1 : 0,
    next: journalNext(journal),
    rows,
  };
}

function aspectLabel(aspect: string): string | undefined {
  return aspect === 'wants' || aspect === 'partner' || aspect === 'situation' ? translate(`journal.aspect.${aspect}`) : undefined;
}

const PURPOSES: readonly string[] = ['evaluate', 'stuck', 'character', 'concern'];

function journalHeading({ created_at, purpose }: Pick<PracticeJournal, 'created_at' | 'purpose'>) {
  return {
    date: formatKoreanDate(created_at, { month: 'long', day: 'numeric' }),
    purpose: purpose && PURPOSES.includes(purpose) ? translate(`journal.purpose.${purpose}`) : null,
  };
}

/** 머리 줄 「10월 23일 · 서연 역 · 평가 받기」. 모르는 칸은 뺀다. */
export function journalMeta(journal: Pick<PracticeJournal, 'created_at' | 'role_name' | 'purpose'>): string {
  const { date, purpose } = journalHeading(journal);
  const name = journal.role_name?.trim();
  return [date, name && translate('journal.role', { name }), purpose].filter(Boolean).join(' · ');
}

/** 제목 — AI 가 본 장면 이름(회차 제목). 없으면 목적·날짜(pen 「배우 일지(노트)」 메모, 24개 중 10·11번). */
export function journalTitle(journal: Pick<PracticeJournal, 'title' | 'created_at' | 'purpose'>): string {
  const title = journal.title?.trim();
  if (title) return title;
  const { date, purpose } = journalHeading(journal);
  return [purpose ?? translate('journal.title'), date].filter(Boolean).join(' · ');
}

// ---- 편집 ----

/** 편집 화면의 고칠 수 있는 값들. 배우의 답(후기·다음·해 보니 글·모르는 것)과 AI 칸의 줄들. */
export type JournalEdit = Record<keyof JournalLines, string[]> & {
  review: string;
  next: string;
  feelingText: string;
  unknown: string;
};

export function editOf(journal: PracticeJournal): JournalEdit {
  return {
    review: journal.answers.review ?? '',
    next: journal.answers.next?.text ?? '',
    feelingText: journal.answers.feeling?.text ?? '',
    unknown: journal.answers.unknown?.text ?? '',
    practice: journal.practice.map((line) => line.text),
    character: journal.character.map((line) => line.text),
    feedback: journal.feedback.map((line) => line.text),
  };
}

/**
 * 고친 값을 PUT 본문으로. 고르지 않은 칸의 선택지(느낌 칩·「없어요」·「아직 안 정했어요」)는 그대로 두고, 글이 빈 AI 줄은 서버가 지운다.
 * 질문 3에 글을 새로 쓰면 「아직 안 정했어요」는 풀린다 — 이제 정한 것이 있다.
 */
export function buildUpdate(journal: PracticeJournal, edit: JournalEdit): JournalUpdateBody {
  const text = (value: string) => value.trim() || null;
  const { answers } = journal;
  const feelingChoice = answers.feeling?.choice ?? null;
  const feelingBody = text(edit.feelingText);
  const unknownBody = text(edit.unknown);
  const nextBody = text(edit.next);
  const edited = <T extends { text: string }>(lines: T[], values: string[]) =>
    lines.map((line, index) => ({ ...line, text: values[index] ?? line.text }));
  return {
    answers: {
      feeling: feelingChoice || feelingBody ? { choice: feelingChoice, text: feelingBody } : null,
      unknown: unknownBody ? { none: false, text: unknownBody } : answers.unknown?.none ? { none: true, text: null } : null,
      next: nextBody ? { undecided: false, text: nextBody } : answers.next?.undecided ? { undecided: true, text: null } : null,
      review: text(edit.review),
    },
    practice: edited(journal.practice, edit.practice),
    character: edited(journal.character, edit.character),
    feedback: edited(journal.feedback, edit.feedback),
  };
}

export const readOptionalJournal = optionalPracticeRead<PracticeJournal>('journal_not_found');

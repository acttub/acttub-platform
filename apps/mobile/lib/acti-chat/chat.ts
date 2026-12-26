/**
 * 액티한테 질문하기(SOMA-1423) — 서버 /v2/acti-chat 의 모양과 채팅 화면이 쓰는 순수 규칙.
 *
 * 채팅은 사람마다 하나다(회차·대본별 방이 없다). 액티 답은 서버가 말풍선 1~3개 · 보기 0~3개 · 인용(대본과 대조해 맞은 것만)으로
 * 나눠 주고, 화면은 그대로 그린다.
 *
 * 요청·응답 타입은 서버 OpenAPI 에서 만든 생성 타입(lib/api/v2-schema.d.ts)이다. 화면은 이 파일의 이름만 쓴다.
 */
import type { components } from '../api/v2-schema';
import { errorCode, errorStatus } from '../api-request.ts';
import { isKorean, translate as t } from '../i18n.ts';

type Schemas = components['schemas'];

/** 말풍선 안 「대사」 하나. 서버가 붙인 대본에서 찾은 것만 준다. `line_index` 는 대본 줄 순서(0부터). */
export type ActiChatQuote = Schemas['ActiChatQuote'];

/** 액티 답은 말풍선 1~3개·보기 0~3개, 내 말은 bubbles=[text]·choices=[]. */
export type ActiChatMessage = Schemas['ActiChatMessage'];

export type ActiChatRole = ActiChatMessage['role'];

export type ActiChatPage = Schemas['ActiChatHistory'];

export type ActiChatSendBody = Schemas['ActiChatSendRequest'];

export type ActiChatSendResult = Schemas['ActiChatSent'];

/** 한 번에 보낼 수 있는 글자 수(앞뒤 공백을 뺀 뒤). 서버 422 acti_chat_invalid_message 와 같은 기준이다. */
export const ACTI_CHAT_TEXT_MAX = 1000;
/** 처음·더 보기에서 받는 메시지 수. */
export const ACTI_CHAT_PAGE = 30;

/** 첫 화면의 예시 질문 — 누르면 바로 보낸다. 값은 번역 키다. */
export const EXAMPLE_KEYS = ['actiChat.exampleNervous', 'actiChat.exampleVoice', 'actiChat.exampleMonologue'] as const;

export function canSendText(text: string): boolean {
  const body = text.trim();
  return body.length > 0 && body.length <= ACTI_CHAT_TEXT_MAX;
}

/**
 * 받은 메시지를 가진 것과 합친다. id 가 같으면 하나만 두고, 오래된 것부터(시각 → 같은 요청이면 내 말 먼저 → id) 줄 세운다.
 * 더 보기·보내기 답·다시 보내기가 겹쳐 와도 같은 말풍선이 두 번 생기지 않는다.
 */
export function mergeChat(have: readonly ActiChatMessage[], incoming: readonly ActiChatMessage[]): ActiChatMessage[] {
  const byId = new Map<string, ActiChatMessage>();
  for (const message of have) byId.set(message.id, message);
  for (const message of incoming) byId.set(message.id, message);
  return [...byId.values()].sort((a, b) => {
    const at = Date.parse(a.created_at) - Date.parse(b.created_at);
    if (at !== 0 && !Number.isNaN(at)) return at;
    if (a.request_id === b.request_id && a.role !== b.role) return a.role === 'actor' ? -1 : 1;
    return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
  });
}

/** 기기에만 있는 내 말 — 답을 기다리는 중이거나 보내지 못한 것. 다시 보내면 같은 요청 id 를 쓴다. */
export type PendingQuestion = {
  key: string;
  requestId: string;
  text: string;
  scriptId: string | null;
  sentAt: string;
  status: 'sending' | 'failed';
};

export type ChatRow =
  | { kind: 'day'; key: string; label: string }
  | { kind: 'message'; key: string; message: ActiChatMessage }
  | { kind: 'pending'; key: string; pending: PendingQuestion };

function localDayKey(iso: string): string | null {
  const at = new Date(iso);
  if (Number.isNaN(at.getTime())) return null;
  return `${at.getFullYear()}-${at.getMonth() + 1}-${at.getDate()}`;
}

/** 날짜 구분 줄 — 오늘 · 어제 · 「12월 24일」(지난해면 연도까지). 기기 시간대 기준이다(말풍선 옆 시각과 같다). */
export function dayLabel(iso: string, now = new Date()): string {
  const at = new Date(iso);
  if (Number.isNaN(at.getTime())) return '';
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const day = new Date(at.getFullYear(), at.getMonth(), at.getDate());
  const diff = Math.round((today.getTime() - day.getTime()) / 86_400_000);
  if (diff === 0) return t('actiChat.today');
  if (diff === 1) return t('actiChat.yesterday');
  const month = at.getMonth() + 1;
  const date = at.getDate();
  if (at.getFullYear() === now.getFullYear()) {
    return isKorean() ? `${month}월 ${date}일` : at.toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
  }
  return isKorean()
    ? `${at.getFullYear()}년 ${month}월 ${date}일`
    : at.toLocaleDateString('en-US', { year: 'numeric', month: 'short', day: 'numeric' });
}

/** 화면에 그릴 줄 — 저장된 메시지(오래된 것부터), 그 아래 기기의 내 말. 날이 바뀌는 곳마다 날짜 줄을 넣는다. */
export function chatRows(messages: readonly ActiChatMessage[], pending: readonly PendingQuestion[], now = new Date()): ChatRow[] {
  const rows: ChatRow[] = [];
  let lastDay: string | null = null;
  const dayBefore = (iso: string) => {
    const key = localDayKey(iso);
    if (!key || key === lastDay) return;
    lastDay = key;
    rows.push({ kind: 'day', key: `day-${key}`, label: dayLabel(iso, now) });
  };
  for (const message of messages) {
    dayBefore(message.created_at);
    rows.push({ kind: 'message', key: message.id, message });
  }
  for (const item of pending) {
    dayBefore(item.sentAt);
    rows.push({ kind: 'pending', key: item.key, pending: item });
  }
  return rows;
}

/** 지금 보일 보기 — 마지막 줄이 액티 답이고 기다리는 내 말이 없을 때만 그 답의 보기다. */
export function visibleChoices(messages: readonly ActiChatMessage[], pending: readonly PendingQuestion[]): string[] {
  if (pending.length > 0) return [];
  const last = messages[messages.length - 1];
  return last?.role === 'acti' ? last.choices.filter((choice) => choice.trim().length > 0) : [];
}

export type BubbleSegment = { kind: 'text'; text: string } | { kind: 'quote'; text: string; quote: ActiChatQuote };

/**
 * 말풍선 글을 글자와 인용으로 자른다. 인용은 그 말풍선(`bubble`)에 든 것만, 「text」 의 첫 등장을 찾는다.
 * 못 찾은 인용은 버린다(글자로 그대로 보인다). 인용 조각의 글자는 「」를 포함한다.
 */
export function bubbleSegments(text: string, bubbleIndex: number, quotes: readonly ActiChatQuote[]): BubbleSegment[] {
  const found: { start: number; end: number; quote: ActiChatQuote }[] = [];
  for (const quote of quotes) {
    if (quote.bubble !== bubbleIndex || !quote.text) continue;
    const needle = `「${quote.text}」`;
    let from = 0;
    let start = text.indexOf(needle, from);
    // 앞 인용과 겹치면 다음 등장을 찾는다.
    while (start >= 0 && found.some((f) => start < f.end && start + needle.length > f.start)) {
      from = start + 1;
      start = text.indexOf(needle, from);
    }
    if (start >= 0) found.push({ start, end: start + needle.length, quote });
  }
  found.sort((a, b) => a.start - b.start);
  const segments: BubbleSegment[] = [];
  let cursor = 0;
  for (const piece of found) {
    if (piece.start > cursor) segments.push({ kind: 'text', text: text.slice(cursor, piece.start) });
    segments.push({ kind: 'quote', text: text.slice(piece.start, piece.end), quote: piece.quote });
    cursor = piece.end;
  }
  if (cursor < text.length) segments.push({ kind: 'text', text: text.slice(cursor) });
  return segments;
}

/** 대본 한 줄(화면 모양). `lib/reading/store` 의 SavedScript.lines 와 같다. */
export type ScriptRow = { type: 'dialogue' | 'direction' | 'scene'; role?: string; text: string };
export type ContextLine = { index: number; type: ScriptRow['type']; role: string | null; text: string; hit: boolean };

/**
 * 인용 카드에 펼칠 대본 앞뒤 줄. 줄 id 로 찾고, 없으면(옛 대본·줄 순서만 있음) 서버가 준 순서로 찾는다. 둘 다 못 찾으면 null.
 */
export function quoteContext(
  script: { lines: readonly ScriptRow[]; lineIds: readonly string[] },
  quote: Pick<ActiChatQuote, 'line_id' | 'line_index'>,
  around = 2,
): ContextLine[] | null {
  let index = script.lineIds.indexOf(quote.line_id);
  if (index < 0) index = Number.isInteger(quote.line_index) && quote.line_index >= 0 && quote.line_index < script.lines.length ? quote.line_index : -1;
  if (index < 0) return null;
  const from = Math.max(0, index - around);
  const to = Math.min(script.lines.length - 1, index + around);
  const out: ContextLine[] = [];
  for (let i = from; i <= to; i++) {
    const line = script.lines[i];
    out.push({ index: i, type: line.type, role: line.type === 'dialogue' ? line.role ?? null : null, text: line.text, hit: i === index });
  }
  return out;
}

export type SendFailure =
  /** 무료 하루 질문을 다 썼다(429 free_acti_chat_daily_limit). Pro 안내를 띄운다. */
  | 'free_limit'
  /** 그 밖의 회원이 하루 질문을 다 했다(429 acti_chat_daily_limit). */
  | 'daily_limit'
  /** 붙인 대본이 없어졌다(404 script_not_found). 대본을 떼고 알린다. */
  | 'script_gone'
  /** 같은 요청의 답을 아직 쓰는 중(409). 잠시 뒤 같은 요청 id 로 다시. */
  | 'in_progress'
  /** 보낼 수 없는 글(422). */
  | 'invalid'
  /** 연결 끊김·시간 초과·모델 실패(502) — 같은 요청 id 로 다시 보낸다. */
  | 'retry';

export function sendFailure(error: unknown): SendFailure {
  const code = errorCode(error);
  const status = errorStatus(error);
  if (code === 'free_acti_chat_daily_limit') return 'free_limit';
  if (code === 'acti_chat_daily_limit' || status === 429) return 'daily_limit';
  if (code === 'script_not_found') return 'script_gone';
  if (code === 'acti_chat_in_progress' || status === 409) return 'in_progress';
  if (code === 'acti_chat_invalid_message' || status === 422) return 'invalid';
  return 'retry';
}

/** 실패한 내 말 옆에 둘 한 줄. 한도는 줄 대신 안내(확인창·알림 줄)로 알린다. */
export function failureNotice(failure: SendFailure): string | null {
  if (failure === 'daily_limit') return t('actiChat.dailyLimit');
  if (failure === 'script_gone') return t('actiChat.scriptGone');
  if (failure === 'in_progress') return t('actiChat.inProgress');
  if (failure === 'invalid') return t('actiChat.invalid');
  return null;
}

/**
 * 배우 게시판(SOMA-873) — 서버 모양과 화면 규칙.
 *
 * 서버는 예전 `/v2/community` 계약(80932a582 이전)을 되살리고 칸 몇 개를 더한다: 글·댓글의 `author_name`(없으면 null),
 * `is_mine`, 글의 `status`(visible|hidden — 신고로 가려진 글은 쓴 사람에게만 보인다), 연락처가 든 글의 422
 * `{"detail":"community_contact_info"}`, 사진 `images: [{id, url}]`(0~5장). 서버는 `mine`·`is_mine` 을 둘 다 준다.
 * 회원 전용이라 게스트는 403 `member_only`, 탈퇴 계정은 403 `account_deactivated` 다.
 *
 * 화면이 쓰는 값은 여기서 한 번에 고른다 — 이름·내 글 여부·작성자 id·미리보기·상대 시각·새 글 점·글쓰기 검사.
 */

import type { Schema } from '@/lib/api/schema';
import { failures } from './api-request.ts';
import { translate } from './i18n.ts';
import { sanitizeInput } from './practice/readable-text.ts';
import { oldestFirst, postedAtLabel } from './time-label.ts';

/** 익명으로 올린 글·댓글이면 `author` 에는 `alias` 만 있고 id·이름은 없다. */
type Authored = {
  author_name?: string | null;
  author?: Partial<Schema<'AuthorPayload'>> | null;
  is_mine?: boolean | null;
  mine?: boolean | null;
  anonymous?: boolean | null;
};

/** 글에 붙은 사진. 목록 글은 최소 첫 장, 상세 글은 전부(순서대로). */
export type CommunityImage = Schema<'CommunityPostImage'>;
export type CommunityPost = Schema<'PostPayload'>;
export type CommunityComment = Schema<'CommentPayload'>;
export type CommunityCategory = Omit<Schema<'CategoryPayload'>, 'description'>;
export type PartnerRecruitment = Schema<'PartnerRecruitmentPayload'>;
export type PracticeMode = PartnerRecruitment['practice_mode'];

/** 서버 신고 사유 가운데 게시판이 쓰는 것. 순서가 화면 순서다. */
export const COMMUNITY_REPORT_REASONS = ['spam', 'abuse', 'sexual', 'privacy', 'other'] as const;
export type CommunityReportReason = (typeof COMMUNITY_REPORT_REASONS)[number];

export const TITLE_MAX = 100;
export const BODY_MAX = 2000;
export const COMMENT_MAX = 1000;
export const REPORT_DETAIL_MAX = 500;
export const MAX_IMAGES = 5;

/** 화면에 쓸 이름 — 익명이면 앱 언어의 익명 이름, 아니면 서버가 준 `author_name`, 없으면 「배우」. */
export function displayName({ author_name, author, anonymous }: Authored): string {
  const name = author_name?.trim() || author?.nickname?.trim();
  if (!anonymous) return name || translate('community.actorFallback');
  const alias = name || author?.alias?.trim() || '익명';
  if (alias === '글쓴이') return translate('community.writerAlias');
  // 서버가 붙인 「익명」·「익명N」은 앱 언어로 옮기고, 모르는 이름은 받은 그대로 쓴다.
  const number = /^익명(\d*)$/.exec(alias)?.[1];
  if (number === undefined) return alias;
  return number ? translate('community.anonymousNumbered', { number }) : translate('community.anonymousName');
}

/** 내 글·댓글인가. */
export function isMine(item: Authored): boolean {
  return item.is_mine ?? item.mine ?? false;
}

/** 차단·기본 얼굴 색에 쓰는 작성자 id. 내 것이거나 서버가 주지 않으면 null. */
export function authorId(item: Authored): string | null {
  return item.author?.id ?? null;
}

/** 기본 얼굴 색을 정할 씨앗 — 작성자 id, 없으면 이름. 같은 사람은 글·댓글 어디서나 같은 색이다. */
export function avatarSeed(item: Authored): string {
  return authorId(item) ?? displayName(item);
}

const classifyPost = failures({ 404: 'gone', '403 account_deactivated': 'deactivated', 403: 'member_only' });

/** 글 상세의 실패. 이미 보여 준 글은 지워졌거나 볼 수 없게 됐을 때만 치운다. */
export function postFailure(error: unknown, shown: boolean) {
  const failure = error ? classifyPost(error) : null;
  return failure === 'other' ? (shown ? null : 'error') : failure;
}

/** 화면에 그릴 댓글 한 줄 — `reply` 면 한 단계 들여 쓴다. */
export type CommentRow = { comment: CommunityComment; reply: boolean };

/**
 * 서버가 준 작성순 댓글을 「상위 댓글 → 그 답글(작성순)」 묶음으로 다시 늘어놓는다. 서버 순서는 건드리지 않고 그리는 순서만 바꾼다.
 * 상위 댓글이 목록에 없는 답글(차단 등으로 안 보이는 사람의 댓글에 단 것)은 제 자리에 들여 쓴 채 둔다.
 */
export function threadComments(comments: CommunityComment[]): CommentRow[] {
  const replies = new Map<string | null, CommunityComment[]>(comments.map((c) => [c.id, []]));
  for (const c of comments) replies.get(c.parent_comment_id ?? null)?.push(c);
  return comments
    .filter((c) => !replies.has(c.parent_comment_id ?? null))
    .flatMap((c) => [
      { comment: c, reply: !!c.parent_comment_id },
      ...(replies.get(c.id) ?? []).map((comment) => ({ comment, reply: true })),
    ]);
}

/**
 * 화면에 그릴 댓글. 이어 받은 것과 내가 쓴 것이 어떤 순서로 와도 작성순(시각, 같으면 id)으로 놓는다.
 * 아직 안 받은 댓글이 있으면(`hasMore`) 내가 방금 쓴 댓글(`written`)과 그 답글은 `late` 로 갈라 「댓글 더 보기」 아래에 둔다 —
 * 받은 것 바로 뒤에 붙이면 사이의 댓글을 건너뛴 자리에 끼어 보인다. 목록을 다시 받아 거기서 빠졌어도 다 받을 때까지는 보인다.
 */
export function commentSections(
  comments: CommunityComment[],
  written: CommunityComment[],
  hasMore: boolean,
): { rows: CommentRow[]; late: CommentRow[] } {
  const mine = new Set(written.map((c) => c.id));
  const have = new Set(comments.map((c) => c.id));
  const all = hasMore ? [...comments, ...written.filter((c) => !have.has(c.id))] : comments;
  const sorted = [...all].sort(oldestFirst);
  // 이미 보이는 댓글에 단 답글은 그 댓글 아래 그대로 둔다.
  const isLate = (c: CommunityComment) => hasMore && mine.has(c.parent_comment_id ?? c.id);
  return { rows: threadComments(sorted.filter((c) => !isLate(c))), late: threadComments(sorted.filter(isLate)) };
}

/**
 * 이 댓글에 답할 때 입력칸에 미리 넣는 「@이름 」. 답글은 모두 상위 댓글 아래 한 단계로 묶여 누구에게 한 말인지 안 보이므로,
 * 답글에 답할 때만 넣는다. 입력칸이 받지 않는 글자는 이름에서도 뺀다 — 남겨 두면 다음 글자를 칠 때 이름이 바뀐다.
 */
function replyMention(target: CommunityComment): string {
  if (!target.parent_comment_id) return '';
  const name = sanitizeInput(displayName(target), 'strict').trim();
  return name ? `@${name} ` : '';
}

/** 쓰던 글에서 앞서 넣은 @이름(`prev`)만 `next` 로 바꾼다. `next` 가 비었으면 뺀다. 나머지 글은 그대로 둔다. */
function swapMention(draft: string, prev: string, next: string): string {
  if (prev) {
    const at = draft.indexOf(prev);
    if (at >= 0) return draft.slice(0, at) + next + draft.slice(at + prev.length);
    // 이름 뒤 빈칸만 지운 경우.
    const bare = prev.trimEnd();
    if (draft.endsWith(bare)) return draft.slice(0, -bare.length) + next;
  }
  return next + draft;
}

/** 댓글 입력칸. `mention` 은 미리 넣은 「@이름 」이라 바꾸거나 뺄 때 이것만 건드린다. */
export type CommentComposer = { draft: string; replyTo: CommunityComment | null; mention: string };
export const EMPTY_COMPOSER: CommentComposer = { draft: '', replyTo: null, mention: '' };

/** 답할 댓글을 바꾼다. 쓰던 글은 두고 앞서 넣은 @이름만 바꾸며, null 이면 @이름만 뺀다. */
export function withReplyTo(composer: CommentComposer, replyTo: CommunityComment | null): CommentComposer {
  const mention = replyTo ? replyMention(replyTo) : '';
  const draft = swapMention(composer.draft, composer.mention, mention);
  if (draft.length <= COMMENT_MAX) return { draft, replyTo, mention };
  // 이름까지 넣으면 글자 수를 넘는다 — 쓰던 글을 자르지 않고 이름을 넣지 않는다.
  return { draft: swapMention(composer.draft, composer.mention, ''), replyTo, mention: '' };
}

/** 보낼 글이 있는가. 미리 넣은 @이름만 있으면 아직 쓴 글이 없는 것이다. */
export function hasCommentText({ draft, mention }: CommentComposer): boolean {
  return swapMention(draft, mention, '').trim().length > 0;
}

/** 신고로 가려져 나만 보는 글인가. */
export function isHiddenPost(post: Partial<Pick<CommunityPost, 'status'>>): boolean {
  return post.status === 'hidden';
}

/** 댓글 단 사람이 글쓴이인가 — 「글쓴이」 배지. 작성자 id 가 없으면 내 글에 내가 단 댓글만 안다. */
export function isPostAuthor(post: CommunityPost, comment: CommunityComment): boolean {
  const postAuthor = authorId(post);
  const commentAuthor = authorId(comment);
  if (postAuthor && commentAuthor) return postAuthor === commentAuthor;
  return isMine(post) && isMine(comment);
}

/**
 * 올리기 직전에 보여 줄 「다른 사람에게 이렇게 보여요」 이름. 서버가 붙이는 이름과 같은 규칙이고, 올린 뒤 `displayName` 이 그리는 이름과 같다.
 * - 글: 익명이면 「익명」, 아니면 null(프로필 이름).
 * - 댓글: 내가 익명 글에 익명으로 달면 「글쓴이」, 이 글에 이미 익명으로 단 적이 있으면 그때 이름(「익명N」) 그대로,
 *   처음이면 번호는 올린 뒤에 정해지므로 null 이 아니라 「익명」 뒤에 번호가 붙는다는 뜻의 `{ numbered: true }`.
 */
export type AnonymousPreview = { kind: 'name'; name: string } | { kind: 'numbered' } | { kind: 'real' };

export function postAnonymousPreview(anonymous: boolean): AnonymousPreview {
  return anonymous ? { kind: 'name', name: translate('community.anonymousName') } : { kind: 'real' };
}

export function commentAnonymousPreview(
  anonymous: boolean,
  post: Pick<CommunityPost, 'anonymous' | 'is_mine' | 'mine'>,
  comments: readonly CommunityComment[],
): AnonymousPreview {
  if (!anonymous) return { kind: 'real' };
  if (post.anonymous && isMine(post)) return { kind: 'name', name: translate('community.writerAlias') };
  const earlier = comments.find((c) => c.anonymous && isMine(c));
  if (earlier) return { kind: 'name', name: displayName(earlier) };
  return { kind: 'numbered' };
}

/** 목록 한 줄 미리보기 — 줄바꿈을 공백으로 눕힌다. 자르기는 화면의 한 줄 말줄임이 한다. */
export function bodyPreview(body: string): string {
  return body.replace(/\s+/g, ' ').trim();
}

/** 제목 없는 글인가(SOMA-1306). 서버는 빈 문자열을 주고, 옛 서버·캐시가 null 을 줘도 같게 본다. */
export function hasPostTitle(post: { title?: string | null }): boolean {
  return !!post.title?.trim();
}

/** 목록·홈·대화방에서 글을 알아볼 한 줄 — 제목, 없으면 본문 첫 부분. */
export function postHeading(post: { title?: string | null; body?: string | null }): string {
  return post.title?.trim() || bodyPreview(post.body ?? '');
}

/** 목록 메타 한 줄: `이름 · 3분 전`. */
export function metaLine(item: Authored & { created_at: string }, now?: Date): string {
  return [displayName(item), postedAtLabel(item.created_at, now)].filter(Boolean).join(' · ');
}

/** 앱이 아는 분류(V86). 이 분류는 서버 이름(한국어) 대신 앱 언어의 이름을 쓴다(11/2 폰 QA, 영어 앱에 한국어 칩). */
// 글쓰기·칩에 쓰는 분류는 자유·질문·홍보 셋이다(V88, 11/2). 오디션 정보·상대역 구함은 꺼졌지만 이름표는 남긴다.
const ACTIVE_CATEGORY_SLUGS = ['free', 'question', 'promo'] as const;
const KNOWN_CATEGORY_SLUGS = [...ACTIVE_CATEGORY_SLUGS, 'audition', 'partner'] as const;

/** 분류 이름 — 아는 분류는 앱 언어로, 모르는(새로 생긴) 분류는 서버가 준 이름 그대로. */
export function categoryLabel(slug: string | null | undefined, serverName: string | null | undefined): string {
  const known = KNOWN_CATEGORY_SLUGS.find((name) => name === slug);
  return known ? translate(`community.category.${known}`) : (serverName ?? '');
}

/** 분류 목록을 못 받았을 때(오프라인) 쓰는 기본 분류. 칩이 「전체」 하나만 남지 않게 한다(11/2 폰 QA). */
export function fallbackCategories(): CommunityCategory[] {
  return ACTIVE_CATEGORY_SLUGS.map((slug) => ({ slug, name: categoryLabel(slug, slug) }));
}

/** 분류 칩 — 맨 앞에 「전체」(빈 slug). 서버가 준 분류 순서대로, 이름은 categoryLabel 로 그린다. */
export function categoryChips(categories: CommunityCategory[]): { slug: string; name: string }[] {
  return [{ slug: '', name: translate('community.all') }, ...categories.map((c) => ({ slug: c.slug, name: categoryLabel(c.slug, c.name) }))];
}

/** 글자 수 — 이모지·한글 조합도 사람이 보는 글자 하나로 센다. */
export function charCount(text: string): number {
  return [...text].length;
}

/** 「올리기」를 켤 수 있는가 — 분류·내용이 있고 길이 안이다. 제목은 선택(SOMA-1306)이라 비어도 되지만 길면 안 된다. */
export function canSubmitPost(input: { category: string | null; title: string; body: string }): boolean {
  return !!input.category && charCount(input.title.trim()) <= TITLE_MAX && isFilled(input.body, BODY_MAX);
}

/** 앞뒤 공백을 걷고 한 글자라도 있으며 길이 안인가. */
export function isFilled(text: string, max: number): boolean {
  const count = charCount(text.trim());
  return count > 0 && count <= max;
}

/** `1,234 / 2,000` 글자 수 표시. */
export function bodyCounter(body: string): string {
  const fmt = (n: number) => n.toLocaleString('en-US');
  return `${fmt(charCount(body))} / ${fmt(BODY_MAX)}`;
}

/** 목록 행 썸네일 — 첫 사진과 장수. 사진이 없으면 null. */
export function listThumb({ images }: Partial<Pick<CommunityPost, 'images'>>): { url: string | null; count: number } | null {
  return images?.[0] ? { url: images[0].url, count: images.length } : null;
}

/**
 * 글 올리기·고치기 실패. 연락처(422 `{"detail":"community_contact_info"}` — 다른 422 사유와 같이 detail 글자로 온다)는
 * 내용 칸에, 사진 수·사진 오류(400 too_many_images · invalid_image)와 그 밖은 버튼 위에 알린다. 글을 묶을 챌린지가 그사이
 * 내려갔으면(404 challenge_not_found) 그대로 다시 보내도 늘 실패하므로 `line_gone` 으로 따로 본다.
 */
export const postWriteFailure = failures({
  '422 community_contact_info': 'contact',
  '400 too_many_images': 'too_many_images',
  '400 invalid_image': 'invalid_image',
  '403 account_deactivated': 'other',
  403: 'member_only',
  '404 challenge_not_found': 'line_gone',
});
export type PostWriteFailure = ReturnType<typeof postWriteFailure>;

/**
 * 게시판을 읽지 못한 까닭 — 회원 전용(게스트 403 member_only)·탈퇴 계정(403 account_deactivated)·내려간 대사(404 challenge_not_found)는 다시 시도해도 같아
 * 챌린지 목록처럼 한 줄로만 알리고, 그 밖은 「다시 시도」를 단다.
 */
export const boardFailure = failures({
  '404 challenge_not_found': 'line_gone',
  '403 account_deactivated': 'deactivated',
  403: 'member_only',
});
export type BoardFailure = ReturnType<typeof boardFailure>;

/**
 * 글 목록에 보일 실패. 이미 보여 준 목록이 있으면 연결 끊김 같은 실패로 치우지 않는다 — 회원 전용·탈퇴·내려간 대사만 화면을 바꾼다.
 */
export function boardListFailure(error: unknown, shown: boolean): BoardFailure | null {
  if (!error) return null;
  const failure = boardFailure(error);
  return shown && failure === 'other' ? null : failure;
}

const BOARD_FAILURE_TEXT = {
  member_only: 'community.memberOnly',
  deactivated: 'errors.withdrawn',
  line_gone: 'communityLine.gone',
  other: 'community.loadFail',
  gone: 'communityPost.goneTitle',
  error: 'communityPost.loadFail',
} as const;

/** 실패 까닭의 문장(글 상세의 `gone`·`error` 까지). */
export function boardFailureMessage(failure: keyof typeof BOARD_FAILURE_TEXT): string {
  return translate(BOARD_FAILURE_TEXT[failure]);
}

// ─── 글쓰기 사진 ────────────────────────────────────────────────────────────────

/** 글쓰기 화면의 사진 한 장. 고른 사진은 바로 올리기 시작하고, 고치는 글의 기존 사진은 처음부터 `done` 이다. */
export type DraftImage = {
  /** 화면 안에서만 쓰는 열쇠. */
  key: string;
  /** 썸네일로 보일 주소 — 기기 파일(고른 사진) 또는 서버 주소(기존 사진). */
  uri: string;
  /** 서버 사진 id. 올리기가 끝나야 생긴다. */
  imageId: string | null;
  status: 'uploading' | 'done' | 'failed';
};

/** 지금 몇 장 더 고를 수 있나. */
export function remainingSlots(drafts: DraftImage[]): number {
  return Math.max(0, MAX_IMAGES - drafts.length);
}

/** 한 번에 여러 장 골랐을 때 남은 자리만큼 앞에서부터 자른다. */
export function takeAllowed<T>(picked: T[], drafts: DraftImage[]): T[] {
  return picked.slice(0, remainingSlots(drafts));
}

/** 글에 실어 보낼 사진 id — 보이는 순서대로, 다 올라간 것만. */
export function imageIdsOf(drafts: DraftImage[]): string[] {
  return drafts.flatMap((d) => (d.status === 'done' && d.imageId ? [d.imageId] : []));
}

/** 사진 상태 요약 — 올리는 중이면 「올리기」를 끄고 「사진 올리는 중…」, 실패한 사진이 있으면 끄고 다시 시도·빼기를 기다린다. */
export function imagesState(drafts: DraftImage[]): 'ready' | 'uploading' | 'failed' {
  if (drafts.some((d) => d.status === 'uploading')) return 'uploading';
  if (drafts.some((d) => d.status === 'failed')) return 'failed';
  return 'ready';
}

/** 고치는 글의 기존 사진을 글쓰기 사진 줄로 옮긴다. */
export function draftsFromPost({ images = [] }: Partial<Pick<CommunityPost, 'images'>>): DraftImage[] {
  return images.map((image) => ({ key: `server-${image.id}`, uri: image.url ?? '', imageId: image.id, status: 'done' }));
}

// 연습 파트너 모집(SOMA-1309) -------------------------------------------------------------

export const PRACTICE_MODES: readonly PracticeMode[] = ['online', 'in_person', 'either'];
/** 역할·시간대 칸 길이(서버와 같다). */
export const RECRUIT_FIELD_MAX = 100;

/** 「올리기」를 켤 수 있는 모집 칸인가 — 역할·시간대가 있고 길이 안이며 연습 방식을 골랐다. */
export function canSubmitRecruit(input: { title: string; roles: string; timeSlots: string; mode: PracticeMode | null }): boolean {
  return (
    input.title.trim().length > 0 &&
    isFilled(input.roles, RECRUIT_FIELD_MAX) &&
    isFilled(input.timeSlots, RECRUIT_FIELD_MAX) &&
    !!input.mode &&
    PRACTICE_MODES.includes(input.mode)
  );
}

export function practiceModeLabel(mode: string | null | undefined): string {
  const known = PRACTICE_MODES.find((name) => name === mode);
  return known ? translate(`community.practiceMode.${known}`) : '';
}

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

import type { components } from './api/v2-schema';
import { classifyUnprocessable, errorCode, errorStatus } from './api-request.ts';
import { translate } from './i18n.ts';
import { sanitizeInput } from './practice/readable-text.ts';
import { postedAtLabel } from './time-label.ts';

export type CommunityAuthor = {
  id?: string | null;
  nickname?: string | null;
  alias?: string | null;
};

type Authored = {
  author_name?: string | null;
  author?: CommunityAuthor | null;
  is_mine?: boolean | null;
  mine?: boolean | null;
  /** 익명으로 올린 글·댓글. 이때 `author` 에는 `alias` 만 있고 id·이름은 없다. */
  anonymous?: boolean | null;
};

/** 글에 붙은 사진. 목록 글은 최소 첫 장, 상세 글은 전부(순서대로). */
export type CommunityImage = { id: string; url: string };

/** 글이 묶인 공개 챌린지의 대사(SOMA-1308). 묶이지 않은 글은 없다(null). 문구가 아니라 챌린지 id 로 묶인다. */
export type CommunityLine = { id: string; line: string; work: string; character?: string | null };

export type CommunityPost = Authored & {
  id: string;
  category_slug: string;
  category_name: string;
  title: string;
  body: string;
  like_count: number;
  comment_count: number;
  liked_by_me: boolean;
  /** 보통 "visible". 신고가 쌓여 가려지면 "hidden" — 쓴 사람만 받는다. */
  status?: string | null;
  images?: CommunityImage[] | null;
  /** 연습 영상 피드백 요청 글이면 영상의 공개 상태(SOMA-1307). 아니면 없거나 null. */
  feedback_request?: { video_status: 'shared' | 'withdrawn' } | null;
  /** 글이 묶인 대사. 없으면 일반 게시판 글이다. */
  challenge?: CommunityLine | null;
  /** 연습 파트너 모집 글이면 모집 정보, 일반 글이면 비었다(SOMA-1309). 제목의 단어로 가르지 않는다. */
  partner_recruitment?: PartnerRecruitment | null;
  created_at: string;
  updated_at?: string | null;
};

export type CommunityComment = Authored & {
  id: string;
  post_id: string;
  body: string;
  created_at: string;
  updated_at?: string | null;
  /** 답글이면 아래에 묶일 상위 댓글 id(한 단계). 일반 댓글·옛 서버는 없다. */
  parent_comment_id?: string | null;
  /** 지워졌거나 가려진 상위 댓글의 빈자리 — 답글 묶음을 잇는다. 내용·작성자가 없다. */
  placeholder?: boolean;
};

export type CommunityCategory = { slug: string; name: string; description?: string | null };

export type CategoryListResponse = { categories: CommunityCategory[] };
export type PostListResponse = { posts: CommunityPost[]; next_cursor?: string | null };
export type CommentListResponse = { comments: CommunityComment[]; next_cursor?: string | null };
export type LikeResponse = { like_count: number; liked_by_me: boolean };

/** 글 만들기. `image_ids` 는 올려 둔 사진 id 0~5개, 보이는 순서대로. */
export type PostWriteBody = {
  category_slug: string;
  title?: string;
  body: string;
  image_ids: string[];
  /** 글을 묶을 공개 챌린지(대사별 이야기). 없으면 일반 글이다. */
  challenge_id?: string;
  anonymous?: boolean;
  /** 기기가 만든 요청 id. 답을 못 받아 다시 눌러도 글이 둘이 되지 않는다. */
  request_id?: string;
};
/** 글 고치기 — 제목·내용·사진(남길 것 + 새로 올린 것, 순서대로)을 통째로 보낸다. 분류는 그대로다. */
export type PostUpdateBody = { title?: string; body: string; image_ids: string[] };

/** 사진 올릴 주소(POST /v2/community/images). `upload_headers` 를 그대로 붙여 PUT 한다. */
export type CommunityImageIntent = {
  image_id: string;
  upload_url: string;
  upload_headers?: Record<string, string> | null;
  expires_at: string;
};

/** 서버 신고 사유(예전 ReportRequest.reason). 순서가 화면 순서다. */
export const COMMUNITY_REPORT_REASONS = ['spam', 'abuse', 'sexual', 'privacy', 'other'] as const;
export type CommunityReportReason = (typeof COMMUNITY_REPORT_REASONS)[number];
export type CommunityReportBody = {
  target_type: 'post' | 'comment';
  target_id: string;
  reason: CommunityReportReason;
  detail?: string;
};

export const TITLE_MAX = 100;
export const BODY_MAX = 2000;
export const COMMENT_MAX = 1000;
export const REPORT_DETAIL_MAX = 500;
export const MAX_IMAGES = 5;

/** 화면에 쓸 이름 — 익명이면 앱 언어의 익명 이름, 아니면 서버가 준 `author_name`, 없으면 「배우」. */
export function displayName(item: Authored): string {
  const name = item.author_name?.trim() || item.author?.nickname?.trim();
  if (item.anonymous) return anonymousDisplayName(name || item.author?.alias?.trim());
  return name || translate('community.actorFallback');
}

/** 서버가 익명에 붙이는 이름(「글쓴이」·「익명」·「익명N」)을 앱 언어로 옮긴다. 모르는 이름은 받은 그대로 쓴다. */
function anonymousDisplayName(alias: string | undefined): string {
  if (!alias) return translate('community.anonymousName');
  if (alias === '글쓴이') return translate('community.writerAlias');
  const numbered = /^익명(\d*)$/.exec(alias);
  if (!numbered) return alias;
  return numbered[1]
    ? translate('community.anonymousNumbered', { number: numbered[1] })
    : translate('community.anonymousName');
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

/** 화면에 그릴 댓글 한 줄 — `reply` 면 한 단계 들여 쓴다. */
/** 글 상세의 실패. 이미 보여 준 글은 지워졌거나 볼 수 없게 됐을 때만 치운다. */
export function postFailure(error: unknown, shown: boolean): 'gone' | 'error' | 'member_only' | 'deactivated' | null {
  if (!error) return null;
  const status = errorStatus(error);
  if (status === 404) return 'gone';
  if (status === 403) return boardFailure(error) === 'deactivated' ? 'deactivated' : 'member_only';
  return shown ? null : 'error';
}

export type CommentRow = { comment: CommunityComment; reply: boolean };

/**
 * 서버가 준 작성순 댓글을 「상위 댓글 → 그 답글(작성순)」 묶음으로 다시 늘어놓는다. 서버 순서는 건드리지 않고 그리는 순서만 바꾼다.
 * 상위 댓글이 목록에 없는 답글(차단 등으로 안 보이는 사람의 댓글에 단 것)은 제 자리에 들여 쓴 채 둔다.
 */
export function threadComments(comments: CommunityComment[]): CommentRow[] {
  const ids = new Set(comments.map((c) => c.id));
  const replies = new Map<string, CommunityComment[]>();
  for (const c of comments) {
    const parent = c.parent_comment_id;
    if (parent && ids.has(parent)) replies.set(parent, [...(replies.get(parent) ?? []), c]);
  }
  const rows: CommentRow[] = [];
  for (const c of comments) {
    const parent = c.parent_comment_id;
    if (parent && ids.has(parent)) continue;
    rows.push({ comment: c, reply: !!parent });
    for (const r of replies.get(c.id) ?? []) rows.push({ comment: r, reply: true });
  }
  return rows;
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
  const sorted = [...all].sort((a, b) => Date.parse(a.created_at) - Date.parse(b.created_at) || (a.id < b.id ? -1 : 1));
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
export function isHiddenPost(post: Pick<CommunityPost, 'status'>): boolean {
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
  return hasPostTitle(post) ? post.title!.trim() : bodyPreview(post.body ?? '');
}

/** "3분 전" — 챌린지 참여작과 같은 표기(lib/time-label). */
export function relativeTime(iso: string, now?: Date): string {
  return postedAtLabel(iso, now);
}

/** 목록 메타 한 줄: `이름 · 3분 전`. */
export function metaLine(item: Authored & { created_at: string }, now?: Date): string {
  const time = relativeTime(item.created_at, now);
  return time ? `${displayName(item)} · ${time}` : displayName(item);
}

/** 앱이 아는 분류(V86). 이 분류는 서버 이름(한국어) 대신 앱 언어의 이름을 쓴다(11/2 폰 QA, 영어 앱에 한국어 칩). */
// 글쓰기·칩에 쓰는 분류는 자유·질문·홍보 셋이다(V88, 11/2). 오디션 정보·상대역 구함은 꺼졌지만 이름표는 남긴다.
const KNOWN_CATEGORY_SLUGS = ['free', 'question', 'promo', 'audition', 'partner'] as const;
const ACTIVE_CATEGORY_SLUGS = ['free', 'question', 'promo'] as const;
type KnownCategorySlug = (typeof KNOWN_CATEGORY_SLUGS)[number];

function isKnownCategory(slug: string): slug is KnownCategorySlug {
  return (KNOWN_CATEGORY_SLUGS as readonly string[]).includes(slug);
}

/** 분류 이름 — 아는 분류는 앱 언어로, 모르는(새로 생긴) 분류는 서버가 준 이름 그대로. */
export function categoryLabel(slug: string | null | undefined, serverName: string | null | undefined): string {
  if (slug && isKnownCategory(slug)) return translate(`community.category.${slug}`);
  return serverName ?? '';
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
  const title = input.title.trim();
  const body = input.body.trim();
  return (
    !!input.category &&
    body.length > 0 &&
    charCount(title) <= TITLE_MAX &&
    charCount(body) <= BODY_MAX
  );
}

/** `1,234 / 2,000` 글자 수 표시. */
export function bodyCounter(body: string): string {
  const fmt = (n: number) => n.toLocaleString('en-US');
  return `${fmt(charCount(body))} / ${fmt(BODY_MAX)}`;
}

/** 목록 행 썸네일 — 첫 사진과 장수. 사진이 없으면 null. */
export function listThumb(post: Pick<CommunityPost, 'images'>): { url: string; count: number } | null {
  const images = post.images ?? [];
  return images[0] ? { url: images[0].url, count: images.length } : null;
}

/**
 * 글 올리기·고치기 실패. 연락처(422 `{"detail":"community_contact_info"}` — 다른 422 사유와 같이 detail 글자로 온다)는
 * 내용 칸에, 사진 수·사진 오류(400 too_many_images · invalid_image)와 그 밖은 버튼 위에 알린다. 글을 묶을 챌린지가 그사이
 * 내려갔으면(404 challenge_not_found) 그대로 다시 보내도 늘 실패하므로 `line_gone` 으로 따로 본다.
 */
export type PostWriteFailure = 'contact' | 'too_many_images' | 'invalid_image' | 'member_only' | 'line_gone' | 'other';

/** 묶으려는·보려는 챌린지(대사)가 없거나 내려갔다. */
function isLineGone(error: unknown): boolean {
  return errorStatus(error) === 404 && errorCode(error) === 'challenge_not_found';
}

export function postWriteFailure(error: unknown): PostWriteFailure {
  const unprocessable = classifyUnprocessable(error);
  if (unprocessable?.kind === 'reason' && unprocessable.code === 'community_contact_info') return 'contact';
  const code = errorCode(error);
  if (errorStatus(error) === 400 && code === 'too_many_images') return 'too_many_images';
  if (errorStatus(error) === 400 && code === 'invalid_image') return 'invalid_image';
  if (errorStatus(error) === 403 && code !== 'account_deactivated') return 'member_only';
  if (isLineGone(error)) return 'line_gone';
  return 'other';
}

/**
 * 게시판을 읽지 못한 까닭 — 회원 전용(게스트 403 member_only)·탈퇴 계정(403 account_deactivated)·내려간 대사(404 challenge_not_found)는 다시 시도해도 같아
 * 챌린지 목록처럼 한 줄로만 알리고, 그 밖은 「다시 시도」를 단다.
 */
export type BoardFailure = 'member_only' | 'deactivated' | 'line_gone' | 'other';

export function boardFailure(error: unknown): BoardFailure {
  if (isLineGone(error)) return 'line_gone';
  if (errorStatus(error) !== 403) return 'other';
  return errorCode(error) === 'account_deactivated' ? 'deactivated' : 'member_only';
}

/**
 * 글 목록에 보일 실패. 이미 보여 준 목록이 있으면 연결 끊김 같은 실패로 치우지 않는다 — 회원 전용·탈퇴·내려간 대사만 화면을 바꾼다.
 */
export function boardListFailure(error: unknown, shown: boolean): BoardFailure | null {
  if (!error) return null;
  const failure = boardFailure(error);
  return shown && failure === 'other' ? null : failure;
}

/** 실패 까닭의 문장. */
export function boardFailureMessage(failure: BoardFailure): string {
  if (failure === 'member_only') return translate('community.memberOnly');
  if (failure === 'deactivated') return translate('errors.withdrawn');
  if (failure === 'line_gone') return translate('communityLine.gone');
  return translate('community.loadFail');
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
  return drafts.filter((d) => d.status === 'done' && d.imageId).map((d) => d.imageId as string);
}

/** 사진 상태 요약 — 올리는 중이면 「올리기」를 끄고 「사진 올리는 중…」, 실패한 사진이 있으면 끄고 다시 시도·빼기를 기다린다. */
export function imagesState(drafts: DraftImage[]): 'ready' | 'uploading' | 'failed' {
  if (drafts.some((d) => d.status === 'uploading')) return 'uploading';
  if (drafts.some((d) => d.status === 'failed')) return 'failed';
  return 'ready';
}

/** 고치는 글의 기존 사진을 글쓰기 사진 줄로 옮긴다. */
export function draftsFromPost(post: Pick<CommunityPost, 'images'>): DraftImage[] {
  return (post.images ?? []).map((image) => ({ key: `server-${image.id}`, uri: image.url, imageId: image.id, status: 'done' as const }));
}

// 연습 파트너 모집(SOMA-1309) -------------------------------------------------------------

export type PartnerRecruitment = components['schemas']['PartnerRecruitmentPayload'];
export type PracticeMode = PartnerRecruitment['practice_mode'];
/** 모집 글 만들기 — 글과 모집 칸이 한 번에 올라간다. 익명·사진 칸은 없다. */
export type PartnerRecruitBody = components['schemas']['PartnerRecruitmentWriteRequest'];

export const PRACTICE_MODES: readonly PracticeMode[] = ['online', 'in_person', 'either'];
/** 역할·시간대 칸 길이(서버와 같다). */
export const RECRUIT_FIELD_MAX = 100;

/** 모집 중인 모집 글인가 — 모집 정보가 있고 마감하지 않았다. */
export function isRecruiting(post: Pick<CommunityPost, 'partner_recruitment'>): boolean {
  return post.partner_recruitment?.status === 'open';
}

/** 모집 글인가(마감 포함). */
export function isRecruitPost(post: Pick<CommunityPost, 'partner_recruitment'>): boolean {
  return !!post.partner_recruitment;
}

/** 「올리기」를 켤 수 있는 모집 칸인가 — 역할·시간대가 있고 길이 안이며 연습 방식을 골랐다. */
export function canSubmitRecruit(input: { title: string; roles: string; timeSlots: string; mode: PracticeMode | null }): boolean {
  const roles = input.roles.trim();
  const slots = input.timeSlots.trim();
  return (
    input.title.trim().length > 0 &&
    roles.length > 0 &&
    slots.length > 0 &&
    charCount(roles) <= RECRUIT_FIELD_MAX &&
    charCount(slots) <= RECRUIT_FIELD_MAX &&
    !!input.mode &&
    PRACTICE_MODES.includes(input.mode)
  );
}

export function practiceModeLabel(mode: string | null | undefined): string {
  return mode === 'online' || mode === 'in_person' || mode === 'either' ? translate(`community.practiceMode.${mode}`) : '';
}

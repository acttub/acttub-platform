/**
 * 챌린지 계약 타입(specs/challenge). 챌린지는 대사 한 줄과 기간이고, 영상은 연습과 같은 videos 를 쓴다.
 *
 * 서버 계약(apps/api/spec/openapi.json, CONTRACT §6-16~§6-20)과 칸을 맞춘다. tests/challenge-api-contract 가
 * 실제 api.ts 호출을 서버 스키마로 대조한다.
 * 챌린지에는 다른 사람의 **현재 프로필 이름만** 보인다 — 사진·소개는 없고 아바타는 이름 첫 글자다.
 */
import type { Schema } from '@/lib/api/schema';
import type { components } from '../api/v2-schema';

/** 대사 목록의 탭. 오늘의 챌린지는 인기·최신에만 고정한다. */
export type ChallengeTab = 'popular' | 'latest' | 'ended' | 'mine';

/** 운영 상태. review·hidden 은 목록·피드에서 빠지고 남의 눈에는 404 다. */
export type ChallengeModeration = 'visible' | 'review' | 'hidden';

/** 기획팀(team)은 주최자가 없고, 사용자 개설(member)은 주최자가 있다(탈퇴하면 비어 있다). */
export type ChallengeOrigin = 'team' | 'member';

/**
 * 참여자 미리보기 — 이름만 보인다(사진·소개는 없다). 아바타는 앱이 첫 글자로 그린다.
 * user_id 는 차단에 쓴다(화면에 보이지 않는다).
 */
export type Participant = Schema<'ChallengeParticipant'>;

export type ChallengeCard = Schema<'Challenge'>;

export type ChallengeListResponse = Schema<'ChallengeList'>;

/** 종료 랭킹이 굳기 전에는 pending 이고 화면은 "집계 중"이다. */
export type RankingState = 'pending' | 'final';

export type ChallengeDetail = Schema<'Challenge'>;

export type EntrySort = 'likes' | 'latest';

export type EntryCard = Schema<'ChallengeEntry'>;

export type EntriesResponse = Schema<'ChallengeEntryPage'>;

// ─── 참여작(challenge.entry) ─────────────────────────────────────────────────

/** 공개 범위. 올리기 화면에서 명시적으로 고른다(미리 선택 없음). */
export type EntryVisibility = 'public' | 'private';

/** 신고 숨김은 작성자가 풀 수 없고, 삭제는 행을 남긴 채 표시만 바뀐다. */
export type EntryStatus = 'visible' | 'hidden_by_report' | 'deleted';

/** 캡션은 300자까지, 선택이다. */
export const CAPTION_MAX = 300;

export type CreateEntryBody = Schema<'ChallengeEntryCreateRequest'>;

export type EntryPatch = Schema<'ChallengeEntryPatchRequest'>;

/** 모자이크본 상태 — 끈 참여작은 null. ready 전·failed 는 공개여도 다른 사람에게 보이지 않는다. */
export type MosaicStatus = 'pending' | 'ready' | 'failed';

/** P03 내 참여작 — 분류와 부모 챌린지가 함께 온다. */
export type MyEntryCard = Schema<'MyChallengeEntry'>;

/** 저장한 영상 한 쪽. 두 수는 목록 길이가 아니라 서버가 전체로 센 것이다. */
export type SavedEntriesResponse = components['schemas']['SavedChallengeEntries'];

export type MyEntriesResponse = Schema<'MyChallengeEntries'>;

export type CreateChallengeBody = Schema<'ChallengeCreateRequest'>;

/** 기간(일). 선택지가 서버 설정이라 타입으로 좁히지 않는다(SOMA-939). */
export type ChallengeDuration = number;

/** 글자 수는 앱·서버가 같은 유니코드 코드 포인트로 센다(이모지 하나 = 1자). */
export const LINE_MAX = 200;
export const WORK_MAX = 100;
export const CHARACTER_MAX = 100;
export const SCENE_NOTE_MAX = 500;

/** 검색은 2자 이상일 때만 찾는다. */
export const SEARCH_MIN_LENGTH = 2;

/** 신고 사유 다섯 개. 화면(A15.4)은 각각을 선택지로 둔다. */
export const REPORT_REASONS = ['copyright', 'inappropriate', 'spam', 'duplicate', 'other'] as const;

export type ReportReason = (typeof REPORT_REASONS)[number];

/** 신고 대상은 참여작·댓글·챌린지 셋이다. */
export type ReportTarget = 'entry' | 'comment' | 'challenge';

export const REPORT_NOTE_MAX = 200;

export type ReportBody = Schema<'ChallengeReportRequest'>;

// ─── 댓글(challenge.react) ───────────────────────────────────────────────────

export const COMMENT_MAX = 500;

/** 한 겹 댓글(답글 없음). 작성자 이름은 현재 프로필 이름이고 탈퇴하면 이름만 바뀐다. */
export type EntryComment = Schema<'EntryComment'>;

export type CommentsResponse = Schema<'EntryCommentPage'>;

export type CreateCommentBody = Schema<'EntryCommentCreateRequest'>;

// ─── 알림함(challenge.notification) ──────────────────────────────────────────

export type NotificationKind =
  | 'entry_liked'
  | 'entry_commented'
  | 'challenge_ended'
  | 'entry_ai_report_ready'
  /** 게시판 — 내 글에 달린 댓글, 내 댓글에 달린 답글(SOMA-1304). `include=community` 로 요청한 앱만 받는다. */
  | 'post_commented'
  | 'comment_replied';

/**
 * 알림함의 한 줄 = 묶음 하나. 같은 group_key(10분 구간)의 좋아요·댓글이 한 줄로 묶인다.
 * 이름·본문·주소는 복사하지 않고 조회 때 현재 권한으로 조립된다.
 */
export type NotificationGroup = Schema<'ChallengeNotificationGroup'>;

export type NotificationsResponse = Schema<'ChallengeNotifications'>;

// ─── 차단(challenge.block) ───────────────────────────────────────────────────

export type BlockedUser = Schema<'BlockedUser'>;

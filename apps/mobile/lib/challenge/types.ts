/**
 * 챌린지 계약 타입(specs/challenge). 챌린지는 대사 한 줄과 기간이고, 영상은 연습과 같은 videos 를 쓴다.
 *
 * 서버 계약(apps/api/spec/openapi.json, CONTRACT §6-16~§6-20)과 칸을 맞춘다. tests/challenge-api-contract 가
 * 실제 api.ts 호출을 서버 스키마로 대조한다.
 */
import type { Schema } from '@/lib/api/schema';

/** 대사 목록의 탭. 오늘의 챌린지는 인기·최신에만 고정한다. */
export type ChallengeTab = 'popular' | 'latest' | 'ended' | 'mine';

/**
 * 참여자 미리보기에는 이름과 프로필 사진을 쓴다. 사진이 없으면 기본 얼굴을 보인다.
 * user_id 는 차단에 쓴다(화면에 보이지 않는다).
 */
export type Participant = Schema<'ChallengeParticipant'>;

/** 공식 대사는 주최자가 없다. 검토·숨김 대사는 남의 목록과 피드에서 빠지고 상세는 404다. */
export type ChallengeCard = Schema<'Challenge'>;

export type ChallengeListResponse = Schema<'ChallengeList'>;

/** 종료 랭킹이 확정되기 전에는 집계 중으로 보인다. */
export type ChallengeDetail = ChallengeCard;

export type EntrySort = 'likes' | 'latest';

export type EntryCard = Schema<'ChallengeEntry'>;

// ─── 참여작(challenge.entry) ─────────────────────────────────────────────────

/** 공개 범위. 올리기 화면의 기본값은 공개다. */
export type EntryVisibility = CreateEntryBody['visibility'];

/** 캡션은 300자까지, 선택이다. */
export const CAPTION_MAX = 300;

export type CreateEntryBody = Schema<'ChallengeEntryCreateRequest'>;

/**
 * P03 내 참여작 — 분류와 부모 챌린지가 함께 온다. 신고 숨김은 작성자가 풀 수 없다.
 * 얼굴 가리기를 켰다면 모자이크본이 준비될 때까지 공개여도 다른 사람에게 보이지 않는다.
 */
export type MyEntryCard = Schema<'MyChallengeEntry'>;

export type MyEntriesResponse = Schema<'MyChallengeEntries'>;

export type CreateChallengeBody = Schema<'ChallengeCreateRequest'>;

/** 글자 수는 앱·서버가 같은 유니코드 코드 포인트로 센다(이모지 하나 = 1자). */
export const LINE_MAX = 200;
export const WORK_MAX = 100;
export const CHARACTER_MAX = 100;
export const SCENE_NOTE_MAX = 500;

/** 검색은 2자 이상일 때만 찾는다. */
export const SEARCH_MIN_LENGTH = 2;

/** 신고 사유 다섯 개. 화면(A15.4)은 각각을 선택지로 둔다. */
export const REPORT_REASONS = ['copyright', 'inappropriate', 'spam', 'duplicate', 'other'] as const satisfies readonly ReportReason[];

export type ReportReason = ReportBody['reason'];

/** 신고 대상은 참여작·댓글·챌린지 셋이다. */
export type ReportTarget = ReportBody['target_type'];

export const REPORT_NOTE_MAX = 200;

export type ReportBody = Schema<'ChallengeReportRequest'>;

// ─── 댓글(challenge.react) ───────────────────────────────────────────────────

export const COMMENT_MAX = 500;

/** 한 겹 댓글(답글 없음). 작성자 이름은 현재 프로필 이름이고 탈퇴하면 이름만 바뀐다. */
export type EntryComment = Schema<'EntryComment'>;

export type CreateCommentBody = Schema<'EntryCommentCreateRequest'>;

// ─── 알림함(challenge.notification) ──────────────────────────────────────────

/**
 * 알림함의 한 줄 = 묶음 하나. 같은 group_key(10분 구간)의 좋아요·댓글이 한 줄로 묶인다.
 * 이름·본문·주소는 복사하지 않고 조회 때 현재 권한으로 조립된다.
 */
export type NotificationGroup = Schema<'ChallengeNotificationGroup'>;

// ─── 차단(challenge.block) ───────────────────────────────────────────────────

export type BlockedUser = Schema<'BlockedUser'>;

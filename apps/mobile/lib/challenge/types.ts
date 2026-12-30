/**
 * 챌린지 계약 타입(specs/challenge). 챌린지는 대사 한 줄과 기간이고, 영상은 연습과 같은 videos 를 쓴다.
 *
 * 서버 계약(apps/api/spec/openapi.json, CONTRACT §6-16~§6-20)과 칸을 맞춘다. tests/challenge-api-contract 가
 * 실제 api.ts 호출을 서버 스키마로 대조한다.
 * 챌린지에는 다른 사람의 **현재 프로필 이름만** 보인다 — 사진·소개는 없고 아바타는 이름 첫 글자다.
 */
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
export type Participant = {
  name: string;
  user_id: string;
  /** 프로필 사진의 짧은 주소. 없거나 탈퇴했거나 얼굴 가림 참여작이면 null(옛 서버는 싣지 않는다). */
  photo_url?: string | null;
};

export type ChallengeCard = {
  id: string;
  line: string;
  work: string;
  character: string | null;
  scene_note: string | null;
  origin: ChallengeOrigin;
  /** 사용자 개설의 주최자 이름. 탈퇴했으면 null 이고 origin 은 member 그대로다. */
  host_name: string | null;
  /** 보는 사람이 이 챌린지의 주최자인지. 참여작이 없을 때만 지울 수 있다. */
  is_host?: boolean;
  starts_at: string;
  ends_at: string;
  featured_on: string | null;
  moderation: ChallengeModeration;
  entry_count: number;
  like_sum: number;
  /** 참여자 셋까지. 나머지는 more_count 로 센다. */
  participants: Participant[];
  more_count: number;
};

export type ChallengeListResponse = {
  /** 오늘의 챌린지. 없으면 null 이고 종료·내 챌린지 탭에서는 오지 않는다. */
  featured: ChallengeCard | null;
  challenges: ChallengeCard[];
  next_cursor: string | null;
};

/** 종료 랭킹이 굳기 전에는 pending 이고 화면은 "집계 중"이다. */
export type RankingState = 'pending' | 'final';

export type ChallengeDetail = ChallengeCard & {
  ranking_state: RankingState | null;
};

export type EntrySort = 'likes' | 'latest';

export type EntryCard = {
  id: string;
  challenge_id: string;
  author: Participant;
  caption: string | null;
  like_count: number;
  comment_count: number;
  view_count: number;
  /** 서버가 계산한 전체 기준 공동 순위. 최신순·좋아요가 모두 0·집계 중이면 null 이다. */
  rank: number | null;
  /** 종료 뒤 마감 때 저장된 좋아요 수. 진행 중이면 null 이다. */
  final_like_count: number | null;
  /** 최초 공개 시각. 재공개해도 그대로다 — 최신순·동점 정렬의 기준. 비공개로 만든 내 참여작은 null 이다. */
  published_at: string | null;
  /** 얼굴 모자이크본이 준비된 참여작이면 모자이크본이다(본인도 같다). */
  playback_url: string | null;
  /** 본인 참여작이고 playback_url 이 모자이크본일 때만 원본 주소(SOMA-809). 옛 서버 응답에는 없다. */
  original_playback_url?: string | null;
  liked: boolean;
  saved: boolean;
  /** 보는 사람 자신의 참여작인지. 본인 재생은 조회수로 세지 않는다. */
  is_mine: boolean;
  /** 최신순에서 가장 최근 참여작 하나에만 참이다. */
  is_new: boolean;
};

export type EntriesResponse = {
  entries: EntryCard[];
  next_cursor: string | null;
  /** 종료 랭킹의 상태. 진행 중이면 null, 마감 집계 뒤 확정 전이면 pending("집계 중")이다. */
  ranking_state: RankingState | null;
};

// ─── 참여작(challenge.entry) ─────────────────────────────────────────────────

/** 공개 범위. 올리기 화면에서 명시적으로 고른다(미리 선택 없음). */
export type EntryVisibility = 'public' | 'private';

/** 신고 숨김은 작성자가 풀 수 없고, 삭제는 행을 남긴 채 표시만 바뀐다. */
export type EntryStatus = 'visible' | 'hidden_by_report' | 'deleted';

/** 캡션은 300자까지, 선택이다. */
export const CAPTION_MAX = 300;

export type CreateEntryBody = {
  request_id: string;
  video_id: string;
  caption?: string;
  visibility: EntryVisibility;
  /** 얼굴 모자이크 — 켜면 다른 사람은 서버가 만든 모자이크본만 본다. 끈 요청은 보내지 않는다(옛 요청과 지문이 같다). */
  face_mosaic?: boolean;
};

export type EntryPatch = {
  caption?: string;
  visibility?: EntryVisibility;
  face_mosaic?: boolean;
};

/** 모자이크본 상태 — 끈 참여작은 null. ready 전·failed 는 공개여도 다른 사람에게 보이지 않는다. */
export type MosaicStatus = 'pending' | 'ready' | 'failed';

/** P03 내 참여작 — 분류와 부모 챌린지가 함께 온다. */
export type MyEntryCard = Omit<EntryCard, 'is_new'> & {
  /** 캡션을 고칠 때마다 오른다(신고의 target_version 과 대조). */
  content_version: number;
  visibility: EntryVisibility;
  status: EntryStatus;
  /** 서버가 매긴 P03 분류 — 확인 중 → 비공개 → 공개 순으로 한 곳에만 든다. */
  category: 'public' | 'private' | 'under_review';
  /** 부모 챌린지가 review·hidden 이면 참여작도 확인 중으로 보인다. */
  challenge_hidden: boolean;
  challenge: { id: string; line: string; work: string; character: string | null; ends_at: string };
  created_at: string;
  /** 얼굴 모자이크를 켰는가(SOMA-809). 옛 서버 응답에는 없다. */
  face_mosaic?: boolean;
  mosaic_status?: MosaicStatus | null;
  /** failed 인 까닭. no_face 면 얼굴을 못 찾아 공개하지 않고 본인의 답을 기다린다. */
  mosaic_failure?: 'no_face' | null;
  /** 영상 첫 장면 JPEG 의 서명 주소(SOMA-845). 아직 없거나 파기됐으면 null, 옛 서버 응답에는 없다. */
  poster_url?: string | null;
};

/** 저장한 영상 한 쪽. 두 수는 목록 길이가 아니라 서버가 전체로 센 것이다. */
export type SavedEntriesResponse = components['schemas']['SavedChallengeEntries'];

export type MyEntriesResponse = {
  counts: { all: number; public: number; private: number; under_review: number };
  entries: MyEntryCard[];
  next_cursor: string | null;
};

export type CreateChallengeBody = {
  request_id: string;
  line: string;
  work: string;
  character?: string;
  scene_note?: string;
  duration_days: number;
};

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

export type ReportBody = {
  request_id: string;
  target_type: ReportTarget;
  target_id: string;
  reason: ReportReason;
  note?: string;
};

// ─── 댓글(challenge.react) ───────────────────────────────────────────────────

export const COMMENT_MAX = 500;

/** 한 겹 댓글(답글 없음). 작성자 이름은 현재 프로필 이름이고 탈퇴하면 이름만 바뀐다. */
export type EntryComment = {
  id: string;
  author: Participant;
  body: string | null;
  created_at: string;
  /** 본인 댓글인지 — 본인만 지울 수 있다. */
  is_mine: boolean;
  /** 작성자가 탈퇴했다 — 이름 자리에 "탈퇴한 사용자"를 보인다. */
  author_withdrawn: boolean;
  /** 신고로 숨겨진 내 댓글은 원래 자리에 "확인 중"으로 나에게만 보인다. */
  status: 'visible' | 'hidden';
};

export type CommentsResponse = {
  comments: EntryComment[];
  next_cursor: string | null;
};

export type CreateCommentBody = {
  request_id: string;
  body: string;
};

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
export type NotificationGroup = {
  group_key: string;
  kind: NotificationKind;
  /** 유효한(취소·삭제되지 않은) 서로 다른 행동자 수. 시스템 사건은 0 이다. */
  actor_count: number;
  /** 유효한 사건 수 — 댓글 묶음은 댓글 수다. */
  event_count: number;
  /** 대표 행동자 이름. 탈퇴했으면 서버가 "탈퇴한 사용자"로 준다. */
  actor_name: string | null;
  /** 게시판 알림은 null. */
  challenge_id: string | null;
  entry_id: string | null;
  comment_id: string | null;
  /** 게시판 알림이 가리키는 글과 새 댓글·답글. 챌린지 알림은 없다. */
  post_id?: string | null;
  community_comment_id?: string | null;
  /** 최신 댓글의 앞부분(볼 수 있을 때만). 행에는 복사하지 않고 조회 때 조립한다. */
  comment_excerpt: string | null;
  /** 묶음의 최신 사건 시각. 목록은 이 순서의 역순이다. */
  latest_at: string;
  /** 포함된 사건이 모두 읽혔는지. */
  read: boolean;
  /** 대상이 삭제·비공개·숨김·차단으로 보이지 않으면 거짓이다(본인 리포트는 예외). */
  target_available: boolean;
  /** 대상이 내 참여작이고 신고·AI 검사로 운영 확인 중이라 숨겨졌으면 참이다. 예전 서버는 보내지 않는다. */
  target_hidden?: boolean;
};

export type NotificationsResponse = {
  groups: NotificationGroup[];
  next_cursor: string | null;
};

// ─── 차단(challenge.block) ───────────────────────────────────────────────────

export type BlockedUser = {
  user_id: string;
  name: string;
  created_at: string;
};

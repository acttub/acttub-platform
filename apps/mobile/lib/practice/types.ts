import type { Filled, Schema } from '@/lib/api/schema';

/**
 * 회차(practice) 계약 타입 — 0.1.0에서 연습은 묶음의 n차이고, 영상은 보관함의 독립 자산이다.
 *
 * 서버 PracticeDtos·ConversationDtos와 OpenAPI가 요청·응답의 정본이다.
 * 화면용 scene·blockage와 묶음 요약은 api.ts가 서버의 평평한 응답에서 구성한다.
 */

/** 회차 진행 상태. 분석 결과의 상태(analysis.status)와 다른 것이다. */
export type PracticeStage = 'analyzing' | 'conversing' | 'closed';

/** 분석 작업(ai_jobs)의 상태. */
export type JobStatus = 'pending' | 'running' | 'succeeded' | 'failed';

/** 분석 결과(analyses)의 상태. 부분 실패는 partial로 남고 대화는 시작된다. */
export type AnalysisStatus = Schema<'PracticeAnalysis'>['status'];

/** 막힘 큰 갈래. 고르지 않으면 '그 외'(막힘 미특정)다. */
export type BlockageCategory = '분석' | '표현' | '그 외';

/** 막힘 세부. 표현의 넷과 '그 외'뿐이고 고르지 않으면 '그 외'다. */
export type BlockageDetail = '감정' | '움직임' | '화술' | '표정' | '캐릭터 분석' | '대사 분석' | '그 외';

// 요청은 빈 값을 허용하지만 회차 응답의 세 칸은 모두 문자열이다.
type ServerPractice = Schema<'Practice'>;

/** 상황·인물·목표. 셋 다 선택이고 비우면 빈 문자열로 저장된다(시작 뒤 불변). */
export type PracticeScene = Pick<ServerPractice, 'situation' | 'character' | 'goal'>;

export type PracticeBlockage = {
  category: BlockageCategory;
  detail: BlockageDetail;
  note: string | null;
};

export type PracticeJob = {
  id: string;
  status: JobStatus;
  failure_reason?: string | null;
  attempt_count?: number;
};

/** 시작·이어하기 응답. 연습한 날은 시작 시각(created_at)으로 센다(lib/practice/counted). */
export type Practice = Pick<ServerPractice, 'id' | 'root_id' | 'ordinal' | 'created_at'> & {
  stage: PracticeStage;
  analysis_status: AnalysisStatus | null;
  job: PracticeJob | null;
};

/** 회차 상세(GET /v2/practices/{id}). 서버의 평평한 응답을 화면용 장면·막힘으로 묶는다. */
export type PracticeDetail = Practice &
  Pick<PracticeResponse, 'video_id' | 'conversation_id' | 'conversation_status' | 'previous_conversations'> & {
    scene: PracticeScene;
    blockage: PracticeBlockage;
  };

/**
 * 분석 공개 요약(`GET /v2/practices/{id}/analysis`, practice.analyze). summary 는 갈래(format)마다 모양이 달라
 * (legacy ObservationPackResponse · video_record_v1 VideoRecordSummaryResponse) 읽는 쪽이 모양을 확인한다.
 */
export type PracticeAnalysis = Omit<Schema<'PracticeAnalysis'>, 'summary'> & { summary: unknown };

/** 폴링이 읽는 것(GET /v2/practices/{id}/status). */
export type PracticeStatus = Pick<PracticeResponse, 'stage' | 'job' | 'analysis_status' | 'close_reason'>;

export type PreviousConversation = Schema<'PreviousConversation'> & { status: ConversationStatus };

/** PracticeDtos.PracticeResponse: 장면·막힘은 응답 최상위에 있다. */
export type PracticeResponse = Practice & PracticeScene &
  Required<Pick<ServerPractice,
    'video_id' | 'close_reason' | 'blockage_note' | 'conversation_id' | 'conversation_count' | 'note_id' | 'note_title'
  >> &
  // 첫 장면 사진(10분 서명 주소)은 만들기 전이나 옛 서버에서 빠진다(SOMA-671).
  // 길이(밀리초)는 스위치가 꺼지면 빠지고 영상이 없거나 길이를 모르면 null이다(SOMA-810).
  Pick<ServerPractice, 'poster_url' | 'video_duration_ms'> & {
    experience_version: 'legacy' | 'three_layers_v1';
    blockage_category: BlockageCategory;
    blockage_detail: BlockageDetail;
    conversation_status: ConversationStatus | null;
    note_kind: NoteKind | null;
    previous_conversations: PreviousConversation[];
  };

type ServerGroup = Schema<'PracticeGroup'>;
// 노트가 생긴 회차 수와 장면별 권장 횟수(지금 3)는 스위치가 꺼지면 빠진다. 옛 자료의 회차 수는 null일 수도 있다(SOMA-810).
export type PracticeGroupResponse = Omit<ServerGroup, 'practices'> &
  Required<Pick<ServerGroup, 'title' | 'last_conversation_at' | 'hidden_at' | 'in_progress_practice_id'>> &
  { practices: PracticeResponse[] };

/**
 * 묶음 목록의 한 줄. 진행 중 회차 id로 복귀시킨다(409의 본문은 코드뿐이다).
 * 서버 제목이 없으면 노트 제목 → 상황 문장 → 대체 제목 순으로 고른다.
 */
export type PracticeGroup = Omit<PracticeGroupResponse, 'tags' | 'last_conversation_at' | 'practices'> & {
  /** 마지막 회차 노트의 제목(초점 원문). record_only 면 null. */
  note_title?: string | null;
  /** 첫 회차의 상황 문장. 노트 제목이 없을 때 쓴다. */
  situation?: string | null;
  tags?: string[];
  last_practiced_at?: string | null;
  /** 가장 최근 회차 중 사진이 있는 회차의 첫 장면 사진. */
  poster_url?: string | null;
  practices: PracticeRound[];
};

export type PracticeGroupFilter = 'all' | 'favorite' | 'recent30';

export type CreatePracticeBody = {
  request_id: string;
  video_id: string;
  /** 묶음 제목(선택, 200자). 비우면 싣지 않고, 목록은 노트 제목 → 상황 → 대체 제목으로 고른다(SOMA-671). */
  title?: string;
  scene: PracticeScene;
  blockage: PracticeBlockage;
  /** 얼굴 가리기(P3.26). 켠 때만 싣는다. */
  face_mosaic?: boolean;
  /** 대화가 닫히면(안 닫히면 하루 뒤) 서버가 영상 파일을 지운다. 켠 때만 싣는다. */
  purge_video_after_coaching?: boolean;
};

/**
 * 영상 없이 말로 시작(SOMA-745). video_id 를 싣지 않고 목적만 보낸다 — 서버가 분석 없이 바로 대화 단계 회차를 만든다.
 */
export type CreateTalkPracticeBody = {
  request_id: string;
  session_purpose: 'stuck' | 'character' | 'concern';
};

/**
 * 리딩 녹음으로 바로 코칭(SOMA-791). 영상 없이 그 리딩 회차의 내 녹음으로 대화 단계 회차를 만든다.
 * 이미 시작한 회차가 있으면 서버가 그 회차를 돌려준다. 422 reading_voice_not_enough_audio · 404 session_not_found.
 */
export type CreateReadingPracticeBody = {
  request_id: string;
  reading_session_id: string;
};

/** 이어하기. video_id가 없으면 서버가 이전 회차의 영상을 그대로 쓴다. */
export type ContinuePracticeBody = Omit<CreatePracticeBody, 'title' | 'video_id'> & { video_id?: string };

// ─── 대화(practice.coach) ────────────────────────────────────────────────────

export type ConversationStatus = 'open' | 'closed';

export type CoachMessage = Required<Schema<'CoachTurn'>> & { role: 'coach' | 'actor' };
export type CoachCardItem = Required<Schema<'CoachResultCardItem'>>;

export type CoachPurpose = Filled<Omit<Schema<'CoachPurpose'>, 'purpose' | 'lines'>> & {
  // 회차 쪽에는 영상 없이 리딩 녹음으로 시작한 대화도 있다.
  purpose: NonNullable<ServerPractice['session_purpose']>;
  // 대사에 해당하는 영상 시각이 없으면 결과 카드와 같이 at이 null이다.
  lines: CoachCardItem[];
};

/**
 * 회차와 1:1인 대화. 열린 대화는 같은 id로 재개하고, 닫힌 뒤 다시 코칭하려면 새 회차다.
 * 동시 요청은 revision으로 가른다(다르면 409 conversation_conflict).
 * 시작 응답을 포함한 코치 응답 수와 상한은 서버가 준다.
 */
export type CoachConversation = Required<Pick<Schema<'CoachConversation'>,
  'id' | 'practice_id' | 'created_at' | 'revision' | 'coach_reply_count' | 'reply_limit'
>> & {
  purpose?: CoachPurpose | null;
  /** 목적 없는 질문 대화에서 지금 코치 질문 아래에 보일 예시 답(0~2개). 옛 서버는 보내지 않는다. */
  answer_examples?: string[];
  status: ConversationStatus;
  close_reason:
    | 'user_ended'
    | 'limit'
    | 'exhausted'
    | 'system_failure'
    | 'purpose_closed'
    | 'input_rejected'
    | 'unknown'
    | null;
  messages: CoachMessage[];
};

/** 시작·답장의 결과. 종료면 노트가 함께 올 수 있다(없을 수도 있다). */
export type CoachTurnResult = {
  conversation: CoachConversation;
  /** 이번 코치 응답. 없을 수 있다(영상만 올린 첫 시작 등). */
  message: string | null;
  note: PracticeNote | null;
};

export type CoachReplyBody = Schema<'CoachReplyRequest'>;

export const COACH_ANSWER_MAX = 300;

// ─── 연습 노트(practice.note) ────────────────────────────────────────────────

/** 종류는 성공·실패 표시가 아니다. 제안이 있으면 action, 초점만 있으면 observation, 둘 다 없으면 record_only. */
export type NoteKind = 'action' | 'observation' | 'record_only' | 'analysis' | 'expression';

export type NoteFormat = 'legacy' | 'v2';

export type NoteQuote = Schema<'CoachNoteQuote'>;

/** Pro 「대사별로 본 것」 한 항목 — 대사·순간, 코치가 본 것, 다음 테이크에 해 볼 것. */
export type NoteLine = Schema<'CoachNoteLine'>;

type ServerNote = Schema<'CoachNote'>;

/**
 * 초점 제목은 record_only일 때, 다음 촬영에서 해볼 제안은 근거가 없을 때 null이다.
 * summary_quotes는 원문 발췌 최대 두 개, fallback은 생성이 두 번 실패해 확인된 것만 남겼다는 뜻이다.
 * my_rating은 노트 조회만 채우며 Pro의 line_notes는 옛 서버에서 오지 않을 수 있다.
 */
export type PracticeNote = Omit<ServerNote, 'format' | 'kind' | 'report'> &
  Required<Pick<ServerNote, 'title' | 'next_take'>> & {
    format: NoteFormat;
    kind: NoteKind;
    /** 서버가 공개용으로 변환한 원문. 내부 출처 목록은 노출하지 않는다. */
    report: ServerNote['report'];
  };

// ─── 노트 평가(practice.note) ────────────────────────────────────────────────

export type NoteRatingValue = NoteRating['rating'];

/** 남긴 평가 — 저장 응답이자 노트 조회의 my_rating. */
export type NoteRating = Schema<'NoteRating'>;

export type NoteRatingBody = Schema<'NoteRatingRequest'>;

// ─── 기록(practice.library 의 연습 묶음) ─────────────────────────────────────

export type PracticeRound = Pick<PracticeResponse,
  'id' | 'ordinal' | 'video_id' | 'created_at' | 'stage' |
  'conversation_id' | 'previous_conversations' | 'video_duration_ms'
> & {
  /** 그 회차의 대화 메시지 수(배우+코치). */
  message_count: number;
  note: Pick<PracticeNote, 'id' | 'title' | 'kind'> | null;
};

export type PracticeGroupDetail = PracticeGroup & {
  video_id: string | null;
  last_conversation_id: string | null;
};

export type GroupPatch = Schema<'PracticeGroupPatch'>;

/** 코치 답을 스트림으로 받을 때 화면이 쥐는 끈. 모두 선택이다 — 없으면 일반 호출과 같다. */
export type CoachStreamCallbacks = {
  /** 코치가 쓰는 글이 한 조각 올 때마다. */
  onDelta?: (text: string) => void;
  /** 쓰던 조각을 버린다(오류·끊김·일반 호출로 전환). */
  onReset?: () => void;
  signal?: AbortSignal;
};

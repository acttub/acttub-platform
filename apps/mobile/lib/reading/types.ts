/**
 * 리딩 대본의 서버 계약 타입(reading.script). 앱에는 생성 타입이 없어 손으로 들며, 모양은
 * `apps/api/spec/openapi.json`의 `Reading*` 컴포넌트(CONTRACT.md §6-14)와 맞춰 둔다 — 계약이
 * 바뀌면 그 스냅샷을 보고 여기를 고친다.
 */
import type { Schema } from '@/lib/api/schema';


/** 대본을 넣은 길. 예시 대본을 저장해도 보통 대본이고 이 값만 sample이다. */
export type ScriptSource = 'file' | 'paste' | 'typed' | 'sample';

/** 줄의 종류. 대사는 배역 하나에 매달리고 지문·장면은 배역이 없다. */
export type LineKind = 'dialogue' | 'direction' | 'scene';

/** 화면이 쓰는 대본 줄(서버 줄을 배역 이름으로 풀어 든다). 장면 줄은 구간 선택의 「장면으로 찾기」 경계다. */
/** lang·speech 는 줄별 말과 상대역이 읽을 글(SOMA-751, line-language). 없으면 앱 표시 언어로 글을 읽는다. */
export type DialogueLine = { type: 'dialogue'; role: string; text: string; lang?: string | null; speech?: string | null };
export type DirectionLine = { type: 'direction'; text: string };
export type SceneLine = { type: 'scene'; text: string };
export type ScriptLine = DialogueLine | DirectionLine | SceneLine;

/** 대본 카드의 상태 칩. 열린 회차 → reading, 마지막 회차 completed → completed, 그 밖 → no_cast. */
export type ScriptCardStatus = 'reading' | 'completed' | 'no_cast';

export type CreateScriptLine = Schema<'ReadingScriptLineInput'>;

/** POST /v2/reading/scripts 본문(옛 대본 옮기기만 쓴다). 같은 request_id·같은 본문은 먼저 만든 대본을 돌려준다. */
export type CreateScriptBody = Schema<'ReadingScriptCreateRequest'>;

/** POST /v2/reading/uploads 응답. 기기는 upload_url 에 content_type 으로 PUT 한 뒤 complete 를 부른다. */
export type ScriptUpload = Schema<'ReadingUpload'>;

/** POST /v2/reading/imports 본문. 글(raw_text)과 올려 둔 파일(upload_id) 가운데 하나만 싣는다. */
export type ImportScriptBody = Schema<'ReadingImportRequest'>;

/** 접수 답. 새 글이면 import_id 와 나눈 결과(status·script_id·failure), 같은 글의 대본이 이미 있으면 duplicate_script_id 만 있다. */
export type ImportTicket = Schema<'ReadingImportTicket'>;

export type ScriptImportFailure = 'not_script' | 'no_characters' | 'script_too_long' | 'script_limit' | 'failed';

/** GET /v2/reading/imports/{id}. */
export type ScriptImport = Schema<'ReadingImport'>;

export type ScriptCharacter = Schema<'ReadingScriptCharacter'>;

/** 「장면으로 찾기」의 한 줄(서버가 나눔). 대사가 없는 장면은 없다. */
export type ScriptScene = Schema<'ReadingScriptScene'>;

export type ScriptLineRecord = Schema<'ReadingScriptLine'>;

/** 목록 카드(R00). 수치는 모두 서버 집계다. */
export type ScriptCard = Schema<'ReadingScriptCard'>;

export type ScriptListResponse = Schema<'ReadingScriptList'>;

export type ReadingSessionStatus = 'in_progress' | 'completed';

/** 대본 상세와 카드가 함께 보는 마지막 회차(그 대본에서 가장 늦게 시작한 회차). */
export type ScriptLastSession = Schema<'ReadingScriptLastSession'>;

/** 상세(R00.5)와 생성·수정 응답. */
export type ScriptDetail = Schema<'ReadingScript'>;

/** PATCH /v2/reading/scripts/{id}/lines/{line_id} 본문(SOMA-669). 보낸 항목만 바뀐다. 줄 id 는 그대로다. */
export type PatchScriptLineBody = Schema<'ReadingScriptLinePatch'>;

/** POST /v2/reading/scripts/{id}/lines/{line_id}/split 본문(SOMA-785). 둘 다 앞뒤 공백을 걷어 비지 않아야 한다. */
export type SplitScriptLineBody = Schema<'ReadingScriptLineSplit'>;

/** POST /v2/reading/scripts/{id}/lines/{line_id}/insert-after 본문(SOMA-816). 대사면 character_id 가 있고 지문·장면이면 없다. */
export type InsertScriptLineBody = Schema<'ReadingScriptLineInsert'>;

/** PATCH /v2/reading/scripts/{id}. 제목과 배역 이름·목소리만 고친다. 줄은 PatchScriptLineBody 로 고친다. */
export type PatchScriptBody = Schema<'ReadingScriptPatch'>;

export type MemorizationStatus = 'memorized' | 'not_yet';

export type LineMemorization = Schema<'ReadingLineMemorization'>;

/** 422 사유 코드(공통 규칙: 본문은 코드 하나). */
export const SCRIPT_ERROR_CODES = [
  'script_too_long',
  'script_limit',
  'no_characters',
  'invalid_characters',
  'request_fingerprint_mismatch',
  'session_limit',
] as const;
export type ScriptErrorCode = (typeof SCRIPT_ERROR_CODES)[number];

// ─── 리딩 회차(reading.cast · reading.session) ──────────────────────────────

export type ReadingMode = 'read' | 'quiz';
/** timed: 핸즈프리 — 내 차례에 말하지 않아도 대사 길이만큼 쉬고 넘어간다(1.1.1). */
export type ReadingAdvance = 'silence' | 'manual' | 'timed';

/** 진행 저장에 싣는 내 줄 하나의 말한 것(기기 음성 인식 결과). 원문과의 비교·통과 판정은 서버가 한다. */
export type LineSaid = { line_id: string; said: string };

/**
 * 원문과 다르게 말한 대사 하나(서버가 비교한 결과, 줄 순서). different_words 는 원문 어절 전부이고 differs 가 노란 표시다.
 * said 가 null 이면 말한 것 없이 결과만 저장된 줄(옛 앱)이라 표시가 없다.
 */
export type DifferentLine = Schema<'ReadingDifferentLine'>;

/** POST /v2/reading/scripts/{id}/sessions. 속성은 시작할 때 정하고 뒤에 바꾸지 않는다. */
export type StartSessionBody = Schema<'ReadingSessionCreateRequest'>;

/** 회차 구간의 이름(서버가 정함). 화면 글(「장면 2」·「대사 5~12번」)은 기기가 번역 키로 만든다. start·end 는 대사 번호. */
export type RangeName =
  | { kind: 'all' | 'dialogues'; scene_no: null; scene_title: null; start: number; end: number }
  | { kind: 'scene'; scene_no: number; scene_title: string | null; start: number; end: number };

/** 진행 중 회차의 K/N. done 은 지난 대사 수, total 은 구간 대사 수. */
export type SessionProgress = Schema<'ReadingSessionProgressCount'>;

/** 회차 목록 카드(R00.5). ordinal 은 그 대본에서 시작한 순(집계). */
export type SessionCard = {
  id: string;
  ordinal: number;
  status: ReadingSessionStatus;
  my_character_ids: string[];
  my_character_names: string[];
  range: { start_dialogue_no: number; end_dialogue_no: number };
  range_name: RangeName;
  /** in_progress 일 때만. */
  progress: SessionProgress | null;
  my_dialogue_count: number;
  recorded_line_count: number;
  elapsed_seconds: number;
  started_at: string;
  ended_at: string | null;
};

export type SessionRecording = Schema<'ReadingSessionRecording'>;

export type SessionDetail = SessionCard & {
  script_id: string;
  mode: ReadingMode;
  start_line_id: string;
  end_line_id: string;
  advance: ReadingAdvance;
  record: boolean;
  /** 다음에 할 대사 줄. completed 면 null. */
  current_line_id: string | null;
  progress_seq: number;
  recordings: SessionRecording[];
  different_lines: DifferentLine[];
  /** 말풍선 하나에 담는 대사 수(SOMA-938) — 서버 설정 READING_CHUNK_LINES. 옛 서버는 안 준다(앱은 10). */
  chunk_lines?: number;
};

/** PATCH /v2/reading/sessions/{id}/progress. seq 가 저장값보다 클 때만 반영된다. */
export type ProgressBody = Omit<Schema<'ReadingSessionProgressRequest'>, 'line_results'> & { line_results?: LineSaid[] };

export type ProgressResponse = Schema<'ReadingSessionProgress'>;

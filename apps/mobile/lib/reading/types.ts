/**
 * 리딩 대본의 서버 계약 타입(reading.script). 앱에는 생성 타입이 없어 손으로 들며, 모양은
 * `apps/api/spec/openapi.json`의 `Reading*` 컴포넌트(CONTRACT.md §6-14)와 맞춰 둔다 — 계약이
 * 바뀌면 그 스냅샷을 보고 여기를 고친다.
 */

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

export type CreateScriptLine = {
  /** 대본 안 줄 순서. 1부터. 대사 번호는 이 순서에서 대사만 세어 얻는다(저장하지 않음). */
  ordinal: number;
  kind: LineKind;
  /** characters 배열의 자리(0부터). 지문·장면은 null. */
  character_index: number | null;
  /** 대사의 말(ISO 639-1). 모르면 null — 옛 서버는 주지 않는다(SOMA-751). */
  lang?: string | null;
  /** 상대역 목소리가 읽을 글(예: 로마자 아랍어 → 아랍 문자). null 이면 text. */
  speech?: string | null;
  text: string;
};

/** POST /v2/reading/scripts 본문(옛 대본 옮기기만 쓴다). 같은 request_id·같은 본문은 먼저 만든 대본을 돌려준다. */
export type CreateScriptBody = {
  request_id: string;
  title: string;
  source: ScriptSource;
  raw_text: string;
  characters: { name: string }[];
  lines: CreateScriptLine[];
};

/** POST /v2/reading/uploads 응답. 기기는 upload_url 에 content_type 으로 PUT 한 뒤 complete 를 부른다. */
export type ScriptUpload = {
  upload_id: string;
  upload_url: string;
  content_type: string;
  expires_at: string;
};

/** POST /v2/reading/imports 본문. 글(raw_text)과 올려 둔 파일(upload_id) 가운데 하나만 싣는다. */
export type ImportScriptBody = {
  request_id: string;
  source: ScriptSource;
  /** 같은 글의 대본이 있어도 새로 나눈다(R2.7 [새로 넣기]). */
  allow_duplicate: boolean;
  /** 대본인지 묻지 않고 나눈다(R2.8 [그래도 나누기]). */
  skip_script_check: boolean;
  /** 배우가 적은 제목(200자까지). 없으면 서버가 정한다(모델이 제목이라 한 줄, 없으면 첫 줄). */
  title?: string;
} & ({ raw_text: string } | { upload_id: string });

/** 접수 답. 새 작업·진행 중 작업이면 import_id, 같은 글의 대본이 이미 있으면 duplicate_script_id. */
export type ImportTicket = { import_id: string | null; duplicate_script_id: string | null };

export type ScriptImportFailure = 'not_script' | 'no_characters' | 'script_too_long' | 'script_limit' | 'failed';

/** GET /v2/reading/imports/{id}. */
export type ScriptImport = {
  id: string;
  status: 'pending' | 'running' | 'succeeded' | 'failed';
  /** percent 는 줄을 다 나눈 뒤 단계(빠진 줄·줄 검토·마무리)까지 센 화면 진행률이다(SOMA-960). 옛 서버는 보내지 않는다. */
  progress: { done_lines: number; total_lines: number; percent?: number };
  script_id: string | null;
  failure: ScriptImportFailure | null;
};

export type ScriptCharacter = {
  id: string;
  name: string;
  order: number;
  /** 상대역 목소리 프리셋 id. null이면 자동(reading.cast). */
  voice_preset: string | null;
  /** 내 배역이 아닐 때 읽을 목소리(서버가 정함). 고정값이면 그 값, 자동이면 대본 전체 순환의 값이다. */
  voice: string;
  dialogue_count: number;
  /** 함께 말하는 줄의 묶음 배역이면 그 줄을 함께 말하는 배역 id들(SOMA-709). 보통 배역은 빈 배열이고 옛 서버면 없다. */
  member_ids?: string[];
  /** 원문에 배역 이름이 없어 서버가 임시 이름(「화자」)을 붙인 독백 배역이면 true(SOMA-597). 이름을 고치면 false 이고 옛 서버면 없다. */
  unnamed?: boolean;
  /** 서버가 대본에서 뽑은 성별·나이대(SOMA-670). 자동 목소리를 고를 때 쓴다. 모르거나 옛 서버면 없다. */
  gender?: 'm' | 'f' | null;
  age_band?: 'child' | 'young' | 'adult' | 'senior' | null;
};

/** 「장면으로 찾기」의 한 줄(서버가 나눔). 대사가 없는 장면은 없다. */
export type ScriptScene = {
  /** 1부터. */
  no: number;
  /** 막·장 머리 줄의 글. 지문으로 나눈 장면은 null이고 화면이 번호로 부른다. */
  title: string | null;
  /** 장면 안 첫·마지막 대사 줄. */
  start_line_id: string;
  end_line_id: string;
  dialogue_count: number;
};

export type ScriptLineRecord = {
  id: string;
  ordinal: number;
  kind: LineKind;
  character_id: string | null;
  text: string;
  /** 대사 줄만 1부터. 지문·장면은 null. */
  dialogue_no: number | null;
};

/** 목록 카드(R00). 수치는 모두 서버 집계다. */
export type ScriptCard = {
  id: string;
  title: string;
  /** 마지막 회차의 내 배역 이름. 회차가 없으면 빈 배열("배역 미선택"). */
  my_character_names: string[];
  dialogue_count: number;
  /** 모든 회차의 녹음 수 합. 삭제 확인(R00.4)에 보여 준다. */
  recording_count: number;
  /** 마지막 회차의 마지막 갱신 시각. 회차가 없으면 null. */
  last_practiced_at: string | null;
  /** 마지막 활동 — 회차가 있으면 last_practiced_at, 없으면 등록 시각. 서버는 늘 채워 보낸다. */
  last_activity_at: string;
  status: ScriptCardStatus;
  created_at: string;
  updated_at: string;
};

export type ScriptListResponse = {
  scripts: ScriptCard[];
  total_count: number;
  in_progress_count: number;
};

export type ReadingSessionStatus = 'in_progress' | 'completed';

/** 대본 상세와 카드가 함께 보는 마지막 회차(그 대본에서 가장 늦게 시작한 회차). */
export type ScriptLastSession = {
  id: string;
  status: ReadingSessionStatus;
  my_character_ids: string[];
  my_character_names: string[];
  started_at: string;
  ended_at: string | null;
};

/** 상세(R00.5)와 생성·수정 응답. */
export type ScriptDetail = {
  id: string;
  title: string;
  source: ScriptSource;
  characters: ScriptCharacter[];
  lines: ScriptLineRecord[];
  scenes: ScriptScene[];
  recording_count: number;
  open_session_id: string | null;
  last_session: ScriptLastSession | null;
  created_at: string;
  updated_at: string;
  /** 상대역 말투(SOMA-1231). 고품질 목소리에만 쓴다. 옛 서버는 보내지 않는다(담담하게로 본다). */
  voice_tone?: VoiceTone;
};

/** 상대역 말투: 담담하게(기본)·장면에 맞게. */
export type VoiceTone = 'neutral' | 'scene';

/** PATCH /v2/reading/scripts/{id}/lines/{line_id} 본문(SOMA-669). 보낸 항목만 바뀐다. 줄 id 는 그대로다. */
export type PatchScriptLineBody = {
  kind?: LineKind;
  /** 대사일 때만. 대사가 아니게 바꾸면 서버가 배역을 뺀다. */
  character_id?: string;
  text?: string;
};

/** POST /v2/reading/scripts/{id}/lines/{line_id}/split 본문(SOMA-785). 둘 다 앞뒤 공백을 걷어 비지 않아야 한다. */
export type SplitScriptLineBody = { first_text: string; second_text: string };

/** POST /v2/reading/scripts/{id}/lines/{line_id}/insert-after 본문(SOMA-816). 대사면 character_id 가 있고 지문·장면이면 없다. */
export type InsertScriptLineBody = { kind: LineKind; character_id?: string; text: string };

/** PATCH /v2/reading/scripts/{id}. 제목과 배역 이름·목소리, 상대역 말투만 고친다. 줄은 PatchScriptLineBody 로 고친다. */
export type PatchScriptBody = {
  title?: string;
  characters?: { id: string; name?: string; voice_preset?: string | null }[];
  voice_tone?: VoiceTone;
};

export type MemorizationStatus = 'memorized' | 'not_yet';

export type LineMemorization = { line_id: string; status: MemorizationStatus; updated_at: string };

/** 422 사유 코드(공통 규칙: 본문은 코드 하나). */
export const SCRIPT_ERROR_CODES = [
  'script_too_long',
  'script_limit',
  'no_characters',
  'invalid_characters',
  'request_fingerprint_mismatch',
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
export type DifferentLine = {
  line_id: string;
  dialogue_no: number;
  said: string | null;
  different_words: { text: string; differs: boolean }[];
};

/** POST /v2/reading/scripts/{id}/sessions. 속성은 시작할 때 정하고 뒤에 바꾸지 않는다. */
export type StartSessionBody = {
  request_id: string;
  my_character_ids: string[];
  mode: ReadingMode;
  start_line_id: string;
  end_line_id: string;
  advance: ReadingAdvance;
  record: boolean;
};

/** 회차 구간의 이름(서버가 정함). 화면 글(「장면 2」·「대사 5~12번」)은 기기가 번역 키로 만든다. start·end 는 대사 번호. */
export type RangeName =
  | { kind: 'all' | 'dialogues'; scene_no: null; scene_title: null; start: number; end: number }
  | { kind: 'scene'; scene_no: number; scene_title: string | null; start: number; end: number };

/** 진행 중 회차의 K/N. done 은 지난 대사 수, total 은 구간 대사 수. */
export type SessionProgress = { done: number; total: number };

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

export type SessionRecording = {
  id: string;
  line_id: string;
  attempt_no: number;
  duration_ms: number;
  content_type: string;
  byte_size: number;
  transcript: string | null;
  transcript_source: 'stt' | 'none';
  playback_url: string | null;
  playback_expires_at: string | null;
};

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
export type ProgressBody = {
  progress_seq: number;
  current_line_id?: string | null;
  elapsed_seconds?: number;
  line_results?: LineSaid[];
  complete?: boolean;
};

export type ProgressResponse = {
  current_line_id: string | null;
  elapsed_seconds: number;
  progress_seq: number;
  status: ReadingSessionStatus;
  /** 적용됐든 옛 순번이라 무시됐든 지금 서버가 아는 값. 완료 저장의 응답이 완료 화면의 「원문과 다르게 말한 대사」다. */
  different_lines: DifferentLine[];
};

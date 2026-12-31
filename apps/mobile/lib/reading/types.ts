/* 서버가 보내는 모양은 OpenAPI에서 가져오고, 화면에서 좁히거나 바꾸는 칸만 여기 둔다. */
import type { Schema } from '@/lib/api/schema';

/** 대본을 넣은 길. 예시 대본을 저장해도 보통 대본이고 이 값만 sample이다. */
export type ScriptSource = Schema<'ScriptSource'>;

/** 줄의 종류. 대사는 배역 하나에 매달리고 지문·장면은 배역이 없다. */
export type LineKind = Schema<'ScriptLineKind'>;

/** 화면이 쓰는 대본 줄(서버 줄을 배역 이름으로 풀어 든다). 장면 줄은 구간 선택의 「장면으로 찾기」 경계다. */
/** lang·speech 는 줄별 말과 상대역이 읽을 글(SOMA-751, line-language). 없으면 앱 표시 언어로 글을 읽는다. */
export type DialogueLine = { type: 'dialogue'; role: string; text: string; lang?: string | null; speech?: string | null };
export type DirectionLine = { type: 'direction'; text: string };
export type SceneLine = { type: 'scene'; text: string };
export type ScriptLine = DialogueLine | DirectionLine | SceneLine;

/** POST /v2/reading/scripts 본문(옛 대본 옮기기만 쓴다). 같은 request_id·같은 본문은 먼저 만든 대본을 돌려준다. */
export type CreateScriptBody = Schema<'ReadingScriptCreateRequest'>;

/** POST /v2/reading/uploads 응답. 기기는 upload_url 에 content_type 으로 PUT 한 뒤 complete 를 부른다. */
export type ScriptUpload = Schema<'ReadingUpload'>;

/** POST /v2/reading/imports 본문. 글(raw_text)과 올려 둔 파일(upload_id) 가운데 하나만 싣는다. */
export type ImportScriptBody = Schema<'ReadingImportRequest'>;

/** 접수 답. 새 글이면 import_id 와 나눈 결과(status·script_id·failure), 같은 글의 대본이 이미 있으면 duplicate_script_id 만 있다. */
export type ImportTicket = Schema<'ReadingImportTicket'>;

export type ScriptImportFailure = Schema<'ScriptImportFailure'>;

/** GET /v2/reading/imports/{id}. */
export type ScriptImport = Schema<'ReadingImport'>;

export type ScriptCharacter = Schema<'ReadingScriptCharacter'>;

/** 「장면으로 찾기」의 한 줄(서버가 나눔). 대사가 없는 장면은 없다. */
export type ScriptScene = Schema<'ReadingScriptScene'>;

/** 목록 카드(R00). 수치는 모두 서버 집계다. */
export type ScriptCard = Schema<'ReadingScriptCard'>;

export type ScriptListResponse = Schema<'ReadingScriptList'>;

/** 대본 상세와 카드가 함께 보는 마지막 회차(그 대본에서 가장 늦게 시작한 회차). */
export type ScriptLastSession = Schema<'ReadingScriptLastSession'>;

/** 상세(R00.5)와 생성·수정 응답. */
export type ScriptDetail = Schema<'ReadingScript'>;

/** PATCH /v2/reading/scripts/{id}/lines/{line_id} 본문(SOMA-669). 보낸 항목만 바뀐다. 줄 id 는 그대로다. */
export type PatchScriptLineBody = Schema<'ReadingScriptLinePatch'>;

/** POST /v2/reading/scripts/{id}/lines/{line_id}/insert-after 본문(SOMA-816). 대사면 character_id 가 있고 지문·장면이면 없다. */
export type InsertScriptLineBody = Schema<'ReadingScriptLineInsert'>;

/** PATCH /v2/reading/scripts/{id}. 제목과 배역 이름·목소리만 고친다. 줄은 PatchScriptLineBody 로 고친다. */
export type PatchScriptBody = Schema<'ReadingScriptPatch'>;

export type MemorizationStatus = Schema<'MemorizationStatus'>;

// ─── 리딩 회차(reading.cast · reading.session) ──────────────────────────────

/** timed: 핸즈프리 — 내 차례에 말하지 않아도 대사 길이만큼 쉬고 넘어간다(1.1.1). */
export type ReadingAdvance = Schema<'ReadingAdvance'>;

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

// 서버 계약보다 좁은 구간 이름을 목록과 상세가 함께 쓴다. 진행 중일 때만 progress가 있다.
export type SessionCard = Omit<Schema<'ReadingSessionCard'>, 'range_name'> & { range_name: RangeName };

export type SessionRecording = Schema<'ReadingSessionRecording'>;

// 줄별 결과와 평가는 이 화면에서 읽지 않는다. 옛 서버는 말풍선 줄 수를 주지 않는다(기본 10, SOMA-938).
export type SessionDetail = Omit<Schema<'ReadingSession'>, 'range_name' | 'line_results' | 'my_rating' | 'chunk_lines'> & {
  range_name: RangeName;
  chunk_lines?: number;
};

/** PATCH /v2/reading/sessions/{id}/progress. seq 가 저장값보다 클 때만 반영된다. */
export type ProgressBody = Omit<Schema<'ReadingSessionProgressRequest'>, 'line_results'> & { line_results?: LineSaid[] };

export type ProgressResponse = Schema<'ReadingSessionProgress'>;

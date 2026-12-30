/**
 * 대본 리딩 저장소(reading.script) — 서버가 정본이다(ADR-031). 목록·상세·저장·수정·삭제는 리딩 API로
 * 가고, 화면 사이에 동기로 넘겨야 하는 "현재 대본" 하나만 메모리에 든다.
 *
 * 0.1.0 이전에는 대본이 AsyncStorage(`acttub.reading.scripts`)에만 있었다. 그 키는 이제 옛 대본을
 * 서버로 옮기는 legacy-migration 만 읽고, 여기서는 쓰지 않는다.
 *
 * 기기가 대본마다 기억하는 것 — 가리기·내 배역 — 은 `acttub.reading.devicePrefs` 에 둔다.
 * 회차는 서버에 있다(reading.session). 녹음은 줄 단위로 서버에 있다(reading.recording) — 옛 회차 전체
 * 녹음은 없다.
 *
 * CI mobile 잡이 무설치 node --test 라 AsyncStorage·api 는 함수 안에서 lazy require 하고, 테스트는
 * configureScriptTransport 로 가짜 서버를 넣는다.
 */
import { deviceStorage as storage } from '../device-storage.ts';
import { LEGACY_SCRIPTS_KEY } from './legacy-migration.ts';
import { scriptTitle } from './script-cards.ts';
import type {
  DifferentLine,
  LineKind,
  PatchScriptBody,
  PatchScriptLineBody,
  SplitScriptLineBody,
  InsertScriptLineBody,
  ProgressBody,
  ProgressResponse,
  ScriptCharacter,
  ScriptDetail,
  ScriptLastSession,
  ScriptListResponse,
  ScriptLine,
  ScriptScene,
  ScriptSource,
  SessionCard,
  SessionDetail,
  StartSessionBody,
} from './types.ts';

export type MaskMode = 'none' | 'mine' | 'all';

/** 기기가 대본마다 기억하는 것. */
export type DevicePrefs = {
  maskMode: MaskMode;
  myRoles: string[];
};

/** 화면이 쓰는 현재 대본. 서버 상세에 기기 설정을 얹은 모양이다. */
export interface SavedScript extends DevicePrefs {
  id: string;
  title: string;
  /** 입력 경로. sample 이면 예시에서 왔을 수 있다(예시 음성을 쓰는지는 서버가 정한다, example-audio). */
  source?: ScriptSource;
  /** 배역 이름(대본의 배역 순서). 줄의 role 과 같은 값이다. */
  roles: string[];
  characters: ScriptCharacter[];
  lines: ScriptLine[];
  /** lines 와 같은 순서의 서버 줄 id. 회차·녹음·암기가 이 id 를 가리킨다. */
  lineIds: string[];
  /** 「장면으로 찾기」 후보(서버가 나눔). */
  scenes: ScriptScene[];
  dialogueCount: number;
  /** 모든 회차의 녹음 수(서버 집계). */
  recordingCount: number;
  /** 마지막 회차(그 대본에서 가장 늦게 시작한 회차). 배역 화면의 기본 선택이 이것이다. */
  lastSession: ScriptLastSession | null;
}

/** 옛 대본 저장소 키. 탈퇴(local-account-wipe)가 녹음 파일을 찾을 때 읽는다. */
export const READING_SCRIPTS_KEY = LEGACY_SCRIPTS_KEY;
const DEVICE_PREFS_KEY = 'acttub.reading.devicePrefs';

/**
 * 옛 저장소에 남은 대본들의 연습 녹음 파일 uri. 탈퇴 때 저장소 키를 지우기 전에 파일부터 지우려고 읽는다
 * (키가 사라지면 파일을 찾을 길이 없다). 값이 깨져 있으면 빈 목록이다.
 */
export function recordingFileUris(raw: string | null): string[] {
  if (!raw) return [];
  try {
    const scripts = JSON.parse(raw) as unknown;
    if (!Array.isArray(scripts)) return [];
    return scripts.flatMap((script) =>
      Array.isArray(script?.recordings)
        ? script.recordings
            .map((recording: { uri?: unknown } | null) => recording?.uri)
            .filter((uri: unknown): uri is string => typeof uri === 'string' && uri.length > 0)
        : [],
    );
  } catch {
    return [];
  }
}

// ── 서버 ─────────────────────────────────────────────────────────────────────

export type ScriptTransport = {
  list(q?: string): Promise<ScriptListResponse>;
  get(id: string): Promise<ScriptDetail>;
  patch(id: string, body: PatchScriptBody): Promise<ScriptDetail>;
  patchLine(id: string, lineId: string, body: PatchScriptLineBody): Promise<ScriptDetail>;
  deleteLine(id: string, lineId: string): Promise<ScriptDetail>;
  splitLine(id: string, lineId: string, body: SplitScriptLineBody): Promise<ScriptDetail>;
  insertLineAfter(id: string, lineId: string, body: InsertScriptLineBody): Promise<ScriptDetail>;
  remove(id: string): Promise<void>;
  /** 회차(reading.session). */
  startSession(scriptId: string, body: StartSessionBody): Promise<SessionDetail>;
  getSession(sessionId: string): Promise<SessionDetail>;
  saveProgress(sessionId: string, body: ProgressBody): Promise<ProgressResponse>;
  listSessions(scriptId: string): Promise<{ sessions: SessionCard[] }>;
  deleteSession(sessionId: string): Promise<void>;
};

let transport: ScriptTransport | null = null;

/** 테스트가 가짜 서버를 넣는다. null 이면 lib/api 로 돌아간다. */
export function configureScriptTransport(next: ScriptTransport | null): void {
  transport = next;
}

function server(): ScriptTransport {
  if (transport) return transport;
  // eslint-disable-next-line @typescript-eslint/no-require-imports
  const { api } = require('../api') as typeof import('../api');
  transport = {
    list: (q) => api.listReadingScripts(q),
    get: (id) => api.getReadingScript(id),
    patch: (id, body) => api.updateReadingScript(id, body),
    patchLine: (id, lineId, body) => api.updateReadingScriptLine(id, lineId, body),
    deleteLine: (id, lineId) => api.deleteReadingScriptLine(id, lineId),
    splitLine: (id, lineId, body) => api.splitReadingScriptLine(id, lineId, body),
    insertLineAfter: (id, lineId, body) => api.insertReadingScriptLineAfter(id, lineId, body),
    remove: (id) => api.deleteReadingScript(id),
    startSession: (scriptId, body) => api.startReadingSession(scriptId, body),
    getSession: (sessionId) => api.getReadingSession(sessionId),
    saveProgress: (sessionId, body) => api.saveReadingProgress(sessionId, body),
    listSessions: (scriptId) => api.listReadingSessions(scriptId),
    deleteSession: (sessionId) => api.deleteReadingSession(sessionId),
  };
  return transport;
}

// ── 기기 설정 ─────────────────────────────────────────────────────────────────

const DEFAULT_PREFS: DevicePrefs = { maskMode: 'none', myRoles: [] };

async function readPrefs(): Promise<Record<string, Partial<DevicePrefs>>> {
  try {
    const raw = await storage().getItem(DEVICE_PREFS_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : null;
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? (parsed as Record<string, Partial<DevicePrefs>>) : {};
  } catch {
    return {};
  }
}

async function writePrefs(id: string, prefs: DevicePrefs | null): Promise<void> {
  try {
    const all = await readPrefs();
    if (prefs) all[id] = prefs;
    else delete all[id];
    await storage().setItem(DEVICE_PREFS_KEY, JSON.stringify(all));
  } catch {}
}

function prefsOf(script: SavedScript): DevicePrefs {
  return { maskMode: script.maskMode, myRoles: script.myRoles };
}

// ── 서버 상세 → 화면 모양 ─────────────────────────────────────────────────────

export function toSavedScript(detail: ScriptDetail, prefs: Partial<DevicePrefs> = {}): SavedScript {
  const characters = [...detail.characters].sort((a, b) => a.order - b.order);
  const nameOf = new Map(characters.map((c) => [c.id, c.name] as const));
  const lines = [...detail.lines].sort((a, b) => a.ordinal - b.ordinal);
  const screenLines: ScriptLine[] = lines.map((line) =>
    line.kind === 'dialogue'
      ? {
          type: 'dialogue',
          role: nameOf.get(line.character_id ?? '') ?? '',
          text: line.text,
          // 줄별 말(SOMA-751). 서버가 준 줄에만 싣는다.
          ...(line.lang ? { lang: line.lang } : {}),
          ...(line.speech ? { speech: line.speech } : {}),
        }
      : { type: line.kind, text: line.text },
  );
  const merged: DevicePrefs = { ...DEFAULT_PREFS, ...prefs };
  return {
    ...merged,
    id: detail.id,
    title: scriptTitle(detail.title),
    source: detail.source,
    roles: characters.map((c) => c.name),
    characters,
    lines: screenLines,
    lineIds: lines.map((l) => l.id),
    scenes: detail.scenes,
    dialogueCount: screenLines.filter((l) => l.type === 'dialogue').length,
    recordingCount: detail.recording_count,
    lastSession: detail.last_session ?? null,
  };
}

// ── 목록·상세·저장·수정·삭제 ───────────────────────────────────────────────────

/** 최근 고친 순 목록(서버). q 는 제목·배역 이름만 찾는다. */
export function listScripts(q?: string): Promise<ScriptListResponse> {
  return server().list(q?.trim() || undefined);
}

let current: SavedScript | null = null;
/** 실행 화면이 쓰는 현재 회차(reading.session). 시작·이어하기 때 채우고 실행 화면을 떠나면 비운다. */
let currentSession: SessionDetail | null = null;

export function getCurrent(): SavedScript | null {
  return current;
}

/** 메모리의 현재 대본·회차를 비운다. 모듈 변수라 탈퇴로 저장소를 지워도 남기 때문이다. */
export function resetReadingState(): void {
  current = null;
  currentSession = null;
  lastRunReview = null;
}

export function isMyRole(role: string): boolean {
  return (current?.myRoles ?? []).includes(role);
}

/** 서버 상세를 현재 대본으로 올린다(기기 설정을 얹어서). */
export async function openScript(detail: ScriptDetail): Promise<SavedScript> {
  const prefs = (await readPrefs())[detail.id] ?? {};
  current = toSavedScript(detail, prefs);
  return current;
}

/** 대본 상세를 서버에서 받는다. 리딩 「현재 대본」은 바꾸지 않는다(코칭 촬영 카드용). */
export function getScriptDetail(id: string): Promise<ScriptDetail> {
  return server().get(id);
}

/**
 * 대본 만들기에서 정한 내 배역을 이 기기에 기억한다. 서버의 내 배역은 리딩 회차에만 있어, 아직 읽지 않은 대본은
 * 「배역 안 고름」으로 보이고 코칭 촬영 카드에서 내 대사를 짚지 못했다. 리딩을 열면 이 배역이 미리 골라진다.
 */
export async function rememberMyRoles(id: string, roles: string[]): Promise<void> {
  const names = roles.filter((r) => r.trim().length > 0);
  if (names.length === 0) return;
  const prev = (await readPrefs())[id] ?? {};
  await writePrefs(id, { ...DEFAULT_PREFS, ...prev, myRoles: names });
}

/** 이 기기에 기억한 내 배역. 없으면 빈 배열. */
export async function rememberedMyRoles(id: string): Promise<string[]> {
  const roles = (await readPrefs())[id]?.myRoles;
  return Array.isArray(roles) ? roles.filter((r): r is string => typeof r === 'string') : [];
}

/** 저장된 대본을 현재 대본으로 불러온다. 못 불러오면 던진다. 없는 대본(404)과 끊긴 연결을 갈라야 할 때 쓴다. */
export async function openIntoCurrent(id: string): Promise<SavedScript> {
  current = await openScript(await server().get(id));
  return current;
}

/** 저장된 대본을 현재 대본으로 불러온다. 까닭을 가리지 않고 못 불러오면 null. */
export async function loadIntoCurrent(id: string): Promise<SavedScript | null> {
  try {
    return await openIntoCurrent(id);
  } catch {
    if (current?.id === id) current = null;
    return null;
  }
}

/** 현재 대본을 서버에서 다시 읽는다. 읽는 사이 대본을 고쳤거나 다른 대본을 열었으면 받은 답을 버리고 null 이다. */
export async function refreshCurrent(): Promise<SavedScript | null> {
  const before = current;
  if (!before) return null;
  const fresh = toSavedScript(await server().get(before.id), prefsOf(before));
  if (current !== before) return null;
  current = fresh;
  return fresh;
}

/** 현재 대본에 부분 수정을 적용한다. 기기가 기억할 것은 저장소에도 적는다. */
export async function updateCurrent(patch: Partial<SavedScript>): Promise<void> {
  if (!current) return;
  current = { ...current, ...patch };
  await writePrefs(current.id, prefsOf(current));
}

/**
 * 제목·배역 이름·목소리만 고친다(R00.3 · reading.cast). 줄·배역 id 는 그대로다. voice_preset 은 키가 있을
 * 때만 바뀐다 — null 이면 "자동"으로 돌아간다.
 */
export async function updateScriptMeta(
  id: string,
  patch: { title?: string; characters?: { id: string; name?: string; voice_preset?: string | null }[] },
): Promise<ScriptDetail> {
  const body: PatchScriptBody = {};
  if (patch.title !== undefined) body.title = patch.title;
  if (patch.characters) {
    body.characters = patch.characters.map((c) => {
      const entry: { id: string; name?: string; voice_preset?: string | null } = { id: c.id };
      if (c.name !== undefined) entry.name = c.name;
      if ('voice_preset' in c) entry.voice_preset = c.voice_preset ?? null;
      return entry;
    });
  }
  const detail = await server().patch(id, body);
  if (current?.id === id) current = await openScript(detail);
  return detail;
}

/**
 * 나누기가 틀린 줄 하나를 고친다(SOMA-669). 바꾼 항목만 보낸다. 줄 id 는 그대로라 회차·녹음·외운 줄이 이어지고,
 * 현재 대본은 서버가 돌려준 상세로 다시 올린다(대사 수·장면이 고친 대로 바뀐다).
 */
export async function editScriptLine(
  id: string,
  lineId: string,
  patch: { kind?: LineKind; characterId?: string; text?: string },
): Promise<ScriptDetail> {
  const body: PatchScriptLineBody = {};
  if (patch.kind !== undefined) body.kind = patch.kind;
  if (patch.characterId !== undefined) body.character_id = patch.characterId;
  if (patch.text !== undefined) body.text = patch.text;
  const detail = await server().patchLine(id, lineId, body);
  if (current?.id === id) current = await openScript(detail);
  return detail;
}

/** 줄 하나를 지운다(SOMA-785). 그 줄의 녹음·외운 줄도 서버에서 함께 지워진다. */
export async function deleteScriptLine(id: string, lineId: string): Promise<ScriptDetail> {
  const detail = await server().deleteLine(id, lineId);
  if (current?.id === id) current = await openScript(detail);
  return detail;
}

/** 줄 하나를 둘로 나눈다(SOMA-785). 앞 글은 그 줄 id 에 남는다. */
export async function splitScriptLine(id: string, lineId: string, first: string, second: string): Promise<ScriptDetail> {
  const detail = await server().splitLine(id, lineId, { first_text: first.trim(), second_text: second.trim() });
  if (current?.id === id) current = await openScript(detail);
  return detail;
}

/**
 * 고른 줄 바로 아래에 새 줄을 넣는다(SOMA-816). 대사면 배역을 같이 보내고 지문·장면이면 배역을 보내지 않는다. 기존 줄 id 는 그대로라
 * 회차·녹음·외운 줄이 이어진다. 현재 대본은 서버가 돌려준 상세로 다시 올린다.
 */
export async function insertScriptLineAfter(
  id: string,
  lineId: string,
  line: { kind: LineKind; characterId?: string | null; text: string },
): Promise<ScriptDetail> {
  const body: InsertScriptLineBody = { kind: line.kind, text: line.text.trim() };
  if (line.kind === 'dialogue' && line.characterId) body.character_id = line.characterId;
  const detail = await server().insertLineAfter(id, lineId, body);
  if (current?.id === id) current = await openScript(detail);
  return detail;
}

/** 지운 회차의 아직 못 올린 녹음을 기기에서 치운다 — 서버가 없는 회차라고 답하면 큐가 파일과 함께 버린다. */
function dropDeletedRecordings(): void {
  void import('./recording-runner').then((runner) => runner.flushRecordingUploads()).catch(() => undefined);
}

/** 대본을 지운다(R00.4). 배역·줄·회차·녹음·암기 상태가 서버에서 함께 지워진다. */
export async function deleteScript(id: string): Promise<void> {
  await server().remove(id);
  if (current?.id === id) current = null;
  await writePrefs(id, null);
  // 서버 삭제 성공 뒤에 이 대본의 합성 음성도 정리한다.
  try {
    const { deleteSpeechFilesOfScript } = await import('../account-files');
    await deleteSpeechFilesOfScript(id);
  } catch {}
  dropDeletedRecordings();
}

// ── 회차(reading.session) ─────────────────────────────────────────────────────

export function getCurrentSession(): SessionDetail | null {
  return currentSession;
}

export function setCurrentSession(session: SessionDetail | null): void {
  currentSession = session;
}

/**
 * 회차를 시작한다. 요청 id 는 화면이 한 번 만들어 재시도에도 같은 값을 쓴다(같은 회차 하나). 같은 대본의
 * 진행 중 회차는 그대로 남는다. 시작한 회차가 현재 회차가 된다.
 */
export async function startSession(scriptId: string, body: StartSessionBody): Promise<SessionDetail> {
  const session = await server().startSession(scriptId, body);
  currentSession = session;
  if (current?.id === scriptId) {
    current = {
      ...current,
      myRoles: current.characters.filter((c) => session.my_character_ids.includes(c.id)).map((c) => c.name),
    };
  }
  return session;
}

export function saveProgress(sessionId: string, body: ProgressBody): Promise<ProgressResponse> {
  return server().saveProgress(sessionId, body);
}

/** 회차 상세를 읽는다(현재 회차를 바꾸지 않는다). 없거나 남의 것이면 null. */
export async function fetchSession(sessionId: string): Promise<SessionDetail | null> {
  try {
    return await server().getSession(sessionId);
  } catch {
    return null;
  }
}

/** 그 대본의 회차 목록(최근순). */
export async function listSessions(scriptId: string): Promise<SessionCard[]> {
  return (await server().listSessions(scriptId)).sessions;
}

/** 회차를 지운다(R00.5). 녹음(파일 포함)이 함께 지워지고 암기 상태는 남는다. */
export async function deleteSession(sessionId: string): Promise<void> {
  await server().deleteSession(sessionId);
  if (currentSession?.id === sessionId) currentSession = null;
  dropDeletedRecordings();
}

// ── 완료 화면 → 다르게 말한 대사 전체(R9.26) ─────────────────────────────────

/** 완료 화면이 R9.26 에 넘기는 이번 회차의 비교 결과. 구간은 현재 대본의 lines 인덱스, different 는 완료 저장 응답의 것이다. */
export type RunReview = {
  sessionId: string;
  startIndex: number;
  endIndex: number;
  myRoles: string[];
  different: DifferentLine[];
};

let lastRunReview: RunReview | null = null;

export function setLastRunReview(review: RunReview | null): void {
  lastRunReview = review;
}

export function getLastRunReview(): RunReview | null {
  return lastRunReview;
}

import AsyncStorage from '@react-native-async-storage/async-storage';

import { deleteDeviceFile } from '@/lib/account-files';
import { api } from '@/lib/api';
import { newRequestId } from '@/lib/request-id';
import { getStoredUser } from '@/lib/token-store';
import { ApiError, NetworkError, RequestAbortError, classifyUnprocessable } from '../api-request.ts';
import { READING_SCRIPTS_KEY } from './store.ts';
import type { CreateScriptBody, ScriptDetail, ScriptLine } from './types.ts';

/**
 * 0.1.0 이전 앱이 기기(AsyncStorage)에 남긴 대본을 서버로 옮긴다(reading.script 「옛 대본」).
 *
 * - 옛 대본에는 원문이 없다. 줄에서 "이름: 대사" 꼴로 되살린 글을 원문으로 두고 입력 경로는 paste다.
 * - 옛 암기 표시(memorized 줄 번호)는 새 줄 id에 대응해 memorized로 올린다(reading.memorization).
 * - 대본마다 서버 저장(과 암기 저장)이 확인된 뒤에만 그 로컬 자료를 지운다. 재시도는 같은 요청 id를 쓴다.
 * - 한도(script_limit)에 걸린 대본과 연결이 끊겨 못 옮긴 대본은 남겨 두고 다음 실행에 다시 한다.
 * - 처음 옮기기를 시작한 계정의 대본이다. 다른 사람이 로그인하면 보내지 않고 기기에 남겨 둔다.
 * - 옛 녹음(회차 전체 한 파일)은 줄 단위와 맞지 않아 올리지 않고 지운다. 따로 알리지 않는다.
 */
/** 요청 id 장부. 옛 대본과 같은 'acttub.' 접두사라 탈퇴 때 함께 지워진다. */
export const LEGACY_MIGRATION_KEY = 'acttub.reading.legacyMigration';

/** 옛 앱의 SavedScript 가운데 옮기는 데 필요한 부분. 나머지 필드는 무시한다. */
type LegacyScript = {
  id: string;
  title?: string;
  roles?: string[];
  lines?: ScriptLine[];
  /** 외운 대사의 줄 인덱스(lines 배열 기준, 0부터). */
  memorized?: number[];
  recordings?: { uri?: string }[];
};

type LegacyMigrationResult = {
  moved: number;
  /** 옮긴 암기 표시 수. */
  memorized: number;
  /** 한도(script_limit)에 걸려 남긴 대본 수. */
  limited: number;
  /** 연결·서버 오류로 남긴 대본 수. 다음 실행에 다시 한다. */
  failed: number;
};

type MigrationState = {
  /** 처음 옮기기를 시작한 계정. */
  owner?: string;
  /** 옛 대본 id → 요청 id. 재시도가 같은 id를 쓰게 한다. */
  requestIds: Record<string, string>;
  /** 다시 보내도 같은 답인 422(한도 제외)로 거절된 대본. 남겨 두되 다시 보내지 않는다. */
  rejected: Record<string, string>;
};

const ownerId = () => getStoredUser()?.id ?? null;

const UNTITLED = /^(제목 없는 대본|Untitled script)$/;
const WRAPPED_RE = /^[(\[（【].*[)\]）】]$/;

/** 줄에서 원문을 되살린다. 대사는 "이름: 대사", 지문은 괄호로 감싸 다시 나눠도 지문이 되게 한다. */
export function rebuildRawText(script: Pick<LegacyScript, 'title' | 'lines'>): string {
  const out: string[] = [];
  const title = script.title?.trim() ?? '';
  if (title && !UNTITLED.test(title)) out.push(title, '');
  for (const line of script.lines ?? []) {
    if (line.type === 'dialogue') out.push(`${line.role}: ${line.text}`);
    else if (line.type === 'direction') out.push(WRAPPED_RE.test(line.text) ? line.text : `(${line.text})`);
    else out.push(line.text);
  }
  return out.join('\n');
}

function toCreateBody(script: LegacyScript, requestId: string): CreateScriptBody {
  const roles = script.roles ?? [];
  const index = new Map(roles.map((role, i) => [role, i] as const));
  const lines = script.lines ?? [];
  return {
    request_id: requestId,
    title: script.title?.trim() || '제목 없는 대본',
    source: 'paste',
    raw_text: rebuildRawText(script),
    characters: roles.map((name) => ({ name })),
    lines: lines.map((line, i) => ({
      ordinal: i + 1,
      kind: line.type,
      character_index: line.type === 'dialogue' ? (index.get(line.role) ?? null) : null,
      text: line.text,
    })),
  };
}

async function readState(): Promise<MigrationState> {
  try {
    const raw = await AsyncStorage.getItem(LEGACY_MIGRATION_KEY);
    const state = raw ? (JSON.parse(raw) as Partial<MigrationState>) : {};
    return { owner: state.owner, requestIds: state.requestIds ?? {}, rejected: state.rejected ?? {} };
  } catch {
    return { requestIds: {}, rejected: {} };
  }
}

function writeState(state: MigrationState) {
  return AsyncStorage.setItem(LEGACY_MIGRATION_KEY, JSON.stringify(state));
}

function saveRemaining(scripts: LegacyScript[]) {
  return AsyncStorage.setItem(READING_SCRIPTS_KEY, JSON.stringify(scripts));
}

async function readLegacyScripts(): Promise<LegacyScript[] | null> {
  try {
    const raw = await AsyncStorage.getItem(READING_SCRIPTS_KEY);
    if (!raw) return null;
    const list = JSON.parse(raw) as unknown;
    return Array.isArray(list) ? list.filter((s): s is LegacyScript => !!s && typeof s.id === 'string') : [];
  } catch {
    return [];
  }
}

/** 옛 암기 표시(줄 인덱스)를 서버 줄 id로 옮긴다. 대사 줄만 대상이다. */
function memorizedLineIds(script: LegacyScript, detail: ScriptDetail): string[] {
  const byOrdinal = new Map(detail.lines.map((l) => [l.ordinal, l] as const));
  const ids: string[] = [];
  for (const index of script.memorized ?? []) {
    const line = byOrdinal.get(index + 1);
    if (line && line.kind === 'dialogue') ids.push(line.id);
  }
  return ids;
}

/** 같은 본문을 다시 보내도 답이 같을 422(한도만 빼고). */
function permanentRejection(error: unknown): string | null {
  const kind = classifyUnprocessable(error);
  if (!kind) return null;
  if (kind.kind === 'client_bug') return 'validation_error';
  return kind.code === 'script_limit' ? null : kind.code;
}

export async function migrateLegacyScripts(): Promise<LegacyMigrationResult> {
  const result: LegacyMigrationResult = { moved: 0, memorized: 0, limited: 0, failed: 0 };
  const scripts = await readLegacyScripts();
  if (scripts === null) return result;
  if (scripts.length === 0) {
    await AsyncStorage.removeItem(READING_SCRIPTS_KEY).catch(() => undefined);
    return result;
  }
  const state = await readState();
  const owner = ownerId();
  if (!owner || (state.owner ?? owner) !== owner) return result;
  if (!state.owner) await writeState(Object.assign(state, { owner }));

  // 옛 녹음 파일은 올리지 않고 지운다. 지운 뒤 목록에서도 빼 두어 다음 실행이 같은 파일을 다시 찾지 않게 한다.
  let remaining = scripts;
  const withRecordings = scripts.filter((s) => (s.recordings ?? []).length > 0);
  if (withRecordings.length > 0) {
    const files = withRecordings.flatMap((s) => (s.recordings ?? []).map((r) => r.uri));
    await Promise.allSettled(files.filter((uri): uri is string => !!uri).map(deleteDeviceFile));
    remaining = remaining.map((s) => ({ ...s, recordings: [] }));
    await saveRemaining(remaining).catch(() => undefined);
  }

  let stopped = false;
  for (const script of scripts) {
    if (stopped || ownerId() !== owner) {
      result.failed += 1;
      continue;
    }
    if (state.rejected[script.id]) continue;
    let requestId = state.requestIds[script.id];
    if (!requestId) {
      requestId = newRequestId();
      state.requestIds[script.id] = requestId;
      await writeState(state);
    }
    try {
      const detail = await api.createReadingScript(toCreateBody(script, requestId));
      const lineIds = memorizedLineIds(script, detail);
      for (const lineId of lineIds) await api.setLineMemorization(lineId, 'memorized');
      result.moved += 1;
      result.memorized += lineIds.length;
      remaining = remaining.filter((s) => s.id !== script.id);
      delete state.requestIds[script.id];
      // 대본마다 서버 저장이 확인된 뒤에만 그 로컬 자료를 지운다.
      await saveRemaining(remaining);
      await writeState(state);
    } catch (error) {
      if (error instanceof ApiError && error.code === 'script_limit') {
        result.limited += 1;
        continue;
      }
      const rejection = permanentRejection(error);
      if (rejection) {
        state.rejected[script.id] = rejection;
        await writeState(state).catch(() => undefined);
        result.failed += 1;
        continue;
      }
      result.failed += 1;
      // 연결이 끊겼으면 나머지도 실패할 것이다. 다음 실행으로 미룬다.
      if (error instanceof NetworkError || error instanceof RequestAbortError) stopped = true;
    }
  }

  if (remaining.length === 0) await AsyncStorage.removeItem(READING_SCRIPTS_KEY).catch(() => undefined);
  return result;
}

/**
 * 로그인·게이트를 지난 뒤 앱 실행마다 한 번 시도한다. 실패한 대본은 기기에 남아 다음 실행에 다시 한다.
 * 옛 대본에는 주인이 적혀 있지 않아 처음 게이트를 지난 계정의 것으로 본다.
 */
let running: Promise<LegacyMigrationResult> | null = null;

export function runLegacyScriptMigrationOnce(): Promise<LegacyMigrationResult> {
  if (running) return running;
  running = migrateLegacyScripts().catch(() => ({ moved: 0, memorized: 0, limited: 0, failed: 0 }));
  return running;
}

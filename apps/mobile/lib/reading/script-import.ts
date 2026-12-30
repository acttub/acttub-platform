/**
 * 대본 넣기(R2)의 서버 나누기(reading.script). 기기는 글이나 파일을 보내고 서버가 그 요청 안에서 배역·대사를 나눠 저장한다.
 * 기기 파서는 없다: 서버가 실패하면 R2.12 를 띄우고 넣은 것은 R2에 남는다.
 *
 * 화면이 고를 팝업은 결과(ImportResult) 하나로 정해진다.
 */
import { api } from '@/lib/api';
import { newRequestId } from '../request-id.ts';
import { errorStatus, failures } from '../api-request.ts';
import { translate as t } from '../i18n.ts';
import { isScriptFileTooLarge } from './file-input.ts';
import { scriptErrorMessage } from './script-errors.ts';
import type { ImportScriptBody, ImportTicket, ScriptImport, ScriptImportFailure, ScriptSource, ScriptUpload } from './types.ts';

/** 접수 답에 끝난 상태가 없을 때 작업을 묻는 간격. 서버 한도(회원당 분당 60회)에 맞춘다. */
const POLL_MS = 1_000;
/** 앱이 기다리는 끝. 그때까지 끝나지 않으면 R2.12 로 끝낸다. */
const IMPORT_TIMEOUT_MS = 120_000;

export type PickedScriptFile = { uri: string; name: string; size: number };

/** 넣을 것 하나. 붙여넣은(쓴) 글이거나, 올려 둔 파일이다. 파일은 원본이 다시 필요할 때(script_upload_used)를 위해 고른 파일도 든다. */
export type ImportInput =
  | { kind: 'text'; text: string; source: ScriptSource }
  | { kind: 'file'; file: PickedScriptFile; uploadId: string };

/**
 * 요청에 붙이는 것. 다시 보낼 때(R2.7 [새로 넣기]·R2.8 [그래도 나누기])도 그대로 따라간다 — 배우가 적은 제목(SOMA-669)이
 * 다시 보낸 요청에서 빠지지 않게 같은 묶음에 둔다.
 */
export type ImportFlags = { allowDuplicate?: boolean; skipScriptCheck?: boolean; title?: string };

/** 서버가 받는 제목 길이. 넘으면 422 라 기기가 자른다. */
export const TITLE_MAX = 200;

// [확인] 하나로 끝나는 알림의 제목과 본문. 실제 번역은 표시할 때 읽는다.
const ALERTS = {
  file_too_large: ['reading.readFail', 'reading.fileTooLarge'],
  file_unreadable: ['reading.readFail', 'reading.fileUnreadable'],
  no_characters: ['reading.noCharactersTitle', 'reading.noCharactersBody'],
  daily_limit: ['reading.dailyLimitTitle', 'reading.dailyLimitBody'],
  too_long: ['reading.tooLongTitle', 'reading.tooLongBody'],
  script_limit: ['reading.scriptLimitTitle', 'reading.scriptLimitBody'],
  busy: ['reading.busyTitle', 'errors.rateLimited'],
  upload_used: ['reading.importFailTitle', 'errors.network'],
  not_allowed: ['reading.importFailTitle', 'errors.forbidden'],
} as const;

/** 중복·대본 아님·무료 한도는 각자 다른 선택지를 보인다. */
export type ImportStop =
  | { kind: keyof typeof ALERTS | 'not_script' | 'free_limit' }
  | { kind: 'duplicate'; scriptId: string }
  | { kind: 'error'; message: string };

export function importAlert(stop: ImportStop): { title: string; message: string } | null {
  if (stop.kind === 'error') return { title: t('reading.importFailTitle'), message: stop.message };
  if (stop.kind === 'duplicate' || stop.kind === 'not_script' || stop.kind === 'free_limit') return null;
  const [title, message] = ALERTS[stop.kind];
  return { title: t(title), message: t(message) };
}

/** cancelled 는 화면을 떠나 기다리기를 그만둔 것이다. 화면은 아무것도 바꾸지 않는다. */
export type ImportResult = { kind: 'saved'; scriptId: string } | { kind: 'cancelled' } | ImportStop;

/** 요청마다 새 request_id 다. 같은 글을 두 번 눌러도 서버가 진행 중인 같은 작업을 돌려준다. */
export function importBody(input: ImportInput, flags: ImportFlags, requestId: string): ImportScriptBody {
  const title = Array.from(flags.title?.trim() ?? '').slice(0, TITLE_MAX).join('');
  const common = {
    request_id: requestId,
    allow_duplicate: flags.allowDuplicate ?? false,
    skip_script_check: flags.skipScriptCheck ?? false,
    ...(title ? { title } : {}),
  };
  return input.kind === 'text'
    ? { ...common, source: input.source, raw_text: input.text }
    : { ...common, source: 'file', upload_id: input.uploadId };
}

/** R2.7·R2.8 에서 다시 보낼 때 붙일 플래그. 그 밖의 멈춤은 다시 보낼 길이 없다. */
export function retryFlags(stop: ImportStop): ImportFlags | null {
  if (stop.kind === 'duplicate') return { allowDuplicate: true };
  if (stop.kind === 'not_script') return { skipScriptCheck: true };
  return null;
}

const failureKind = failures({
  script_split_consent_required: 'not_allowed',
  script_split_daily_limit: 'daily_limit',
  script_file_too_large: 'file_too_large',
  script_file_unreadable: 'file_unreadable',
  script_too_long: 'too_long',
  script_limit: 'script_limit',
  free_script_limit: 'free_limit',
  script_upload_busy: 'busy',
  script_upload_used: 'upload_used',
  // 404의 코드 글자를 보이지 않는다. 원본이 없으면 파일을 다시 고르게 하고 작업이 없으면 공용 문구.
  script_upload_not_found: 'file_unreadable',
  import_not_found: 'missing',
});

const networkFailure = (): ImportStop => ({ kind: 'error', message: t('errors.network') });

function stopOf(error: unknown): ImportStop {
  const kind = failureKind(error);
  if (kind === 'missing') return networkFailure();
  return kind === 'other' ? { kind: 'error', message: scriptErrorMessage(error) } : { kind };
}

const STOP_BY_FAILURE: Record<ScriptImportFailure, () => ImportStop> = {
  not_script: () => ({ kind: 'not_script' }),
  no_characters: () => ({ kind: 'no_characters' }),
  script_too_long: () => ({ kind: 'too_long' }),
  script_limit: () => ({ kind: 'script_limit' }),
  failed: networkFailure,
};

/** 끝난 작업이면 그 결과, 아니면 null. */
function outcomeOf(job: ImportTicket | ScriptImport): ImportResult | null {
  if (job.status === 'succeeded' && job.script_id) return { kind: 'saved', scriptId: job.script_id };
  if (job.status === 'failed') return STOP_BY_FAILURE[job.failure ?? 'failed']();
  return null;
}

/**
 * 접수하고 결과를 받는다. 접수 답에 끝난 상태가 있으면 그대로 끝낸다. 없거나 나누는 중이면(접수만 하는 옛 서버, 앞서 보낸 같은
 * 요청을 아직 나누는 중) 끝날 때까지 묻는다. 묻다가 연결이 끊겨도 시간 초과까지 계속 묻는다.
 */
export async function runImport(body: ImportScriptBody, signal?: AbortSignal): Promise<ImportResult> {
  // 떠난 뒤에도 접수는 한다 — 파일 읽기를 기다리는 사이 뒤로 가도 대본은 저장돼야 한다(10-27). 묻기만 멈춘다.
  const deadline = Date.now() + IMPORT_TIMEOUT_MS;
  let ticket: ImportTicket;
  try {
    ticket = await api.importScript(body);
  } catch (error) {
    return stopOf(error);
  }
  if (ticket.duplicate_script_id) return { kind: 'duplicate', scriptId: ticket.duplicate_script_id };
  if (!ticket.import_id) return networkFailure();
  let done = outcomeOf(ticket);
  // 첫 물음은 바로 하고, 그다음부터 간격을 둔다.
  for (let wait = 0; !done; wait = POLL_MS) {
    if (Date.now() + wait > deadline) return networkFailure();
    if (wait) await new Promise((resolve) => setTimeout(resolve, wait));
    if (signal?.aborted) return { kind: 'cancelled' };
    try {
      done = outcomeOf(await api.getScriptImport(ticket.import_id));
    } catch (error) {
      if (!isTransient(error)) return stopOf(error);
    }
  }
  return done;
}

/** 다시 물으면 풀릴 수 있는 오류 — 끊김·시간 초과·5xx·분당 한도. */
function isTransient(error: unknown): boolean {
  const status = errorStatus(error);
  return status === null || status === 0 || status === 429 || status >= 500;
}

export type UploadResult = { kind: 'uploaded'; uploadId: string } | { kind: 'unread'; uploadId: string } | ImportStop;

/**
 * 고른 파일을 올리고 서버가 글자를 뽑게 한다(올릴 자리 → PUT → 읽기). 50MB 넘는 파일은 올리지 않는다.
 * 형식·글자 문제는 서버가 답한다(R2.4). 읽기 자리가 없으면(429) 올린 것은 두고 unread 다 — [다음]이 다시 읽는다.
 */
export async function uploadScriptFile(file: PickedScriptFile): Promise<UploadResult> {
  if (isScriptFileTooLarge(file.size)) return { kind: 'file_too_large' };
  let upload: ScriptUpload;
  try {
    upload = await api.createScriptUpload({ file_name: file.name, byte_size: file.size });
  } catch (error) {
    return stopOf(error);
  }
  try {
    const put = await api.startUploadToUrl(upload.upload_url, file.uri, upload.content_type).result;
    if (put.kind !== 'uploaded') return networkFailure();
  } catch {
    // 저장소 PUT 의 오류에는 사유 코드가 없다(공용 업로드 문구·기기 영어 메시지). R2.12 공용 문구로 접는다.
    return networkFailure();
  }
  const uploadId = upload.upload_id;
  try {
    await api.completeScriptUpload(uploadId);
    return { kind: 'uploaded', uploadId };
  } catch (error) {
    const stop = stopOf(error);
    return stop.kind === 'busy' ? { kind: 'unread', uploadId } : stop;
  }
}

/**
 * [다음] 한 번. 파일은 먼저 읽기를 다시 부른다(읽은 원본이면 서버가 바로 204 — 고를 때 읽기 자리가 없던 파일도 여기서 읽힌다).
 * 원본이 이미 대본이 됐으면(script_upload_used) 고른 파일을 다시 올려 새 upload_id 로 한 번 더 보내고 onUploaded 로 알린다.
 */
export async function runScriptImport(
  input: ImportInput,
  flags: ImportFlags,
  onUploaded: (uploadId: string) => void,
  signal?: AbortSignal,
): Promise<ImportResult> {
  if (signal?.aborted) return { kind: 'cancelled' };
  const submit = (next: ImportInput) => runImport(importBody(next, flags, newRequestId()), signal);
  if (input.kind === 'text') return submit(input);
  try {
    await api.completeScriptUpload(input.uploadId);
  } catch (error) {
    return stopOf(error);
  }
  const result = await submit(input);
  if (result.kind !== 'upload_used') return result;
  const again = await uploadScriptFile(input.file);
  if (again.kind === 'unread') return { kind: 'busy' };
  if (again.kind !== 'uploaded') return again;
  onUploaded(again.uploadId);
  return submit({ ...input, uploadId: again.uploadId });
}

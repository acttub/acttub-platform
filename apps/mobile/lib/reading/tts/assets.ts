/**
 * 기기 목소리(Supertonic 3) 파일 받기 — 모델 네 개와 작은 JSON 셋(설정·글자표·목소리 스타일). 앱에 넣지 않고 처음 쓸 때 받는다.
 *
 * 모델은 진행률과 이어받기가 있어야 해서 legacy DownloadResumable 로 받는다(SOMA-494). 새 File API 에는 둘 다 없다.
 * - `<이름>.part` 에 받고 크기가 맞을 때만 제자리로 옮긴다(download-plan).
 * - 앱이 배경으로 가면 멈추고 이어받기 값을 `<이름>.resume` 에 남긴다. 돌아오면 이어서 받는다. 앱이 죽었으면 다음 시도에서 그 값(iOS)
 *   또는 남은 .part 크기(Android)로 이어받는다.
 */
import { Directory, File, Paths } from 'expo-file-system';
import * as Legacy from 'expo-file-system/legacy';
import { AppState, Platform } from 'react-native';

import type { Filled, Schema } from '../../api/schema.ts';
import { checkDownloaded, hasEnoughSpace, missingBytes, planModelDownload } from './download-plan.ts';
import { createDownloadProgress, type DownloadProgress, type VoiceProgress } from './download-progress.ts';
import { FP16_UNPACK_CHUNK, halfToFloatBytes } from './half-float.ts';
import { VoicePrepareError, voiceErrorKind, type VoiceErrorKind } from './voice-errors.ts';

/** 남의 저장소라 움직이는 main 이 아니라 확인한 커밋에서 받는다. 커밋을 올릴 때는 아래 이름·크기와 맞춰 본다. */
const SUPERTONE = 'https://huggingface.co/Supertone/supertonic-3/resolve/3cadd1ee6394adea1bd021217a0e650ede09a323';

/** 원본(fp32, 398MB) 또는 받는 양을 절반으로 줄인 묶음(fp16, 200MB, SOMA-747). */
export type Variant = 'fp32' | 'fp16';
type Asset = { name: string; bytes: number };

/**
 * 모델 하나의 파일. fp16 묶음은 구조 파일(graph)과 fp16 가중치를 받고, 가중치는 폰에서 한 번 fp32 로 풀어 둔다. 구조 파일이 그 파일을
 * 「외부 데이터」로 가리키므로 실행되는 모델은 원본과 같다. 만드는 법: ~/.acttub-work/tts-fp16/split.py(Supertonic 3 원본에서 변환).
 */
const model = (base: string, onnx: number, graph: number, f16: number) => ({
  onnx: { name: `${base}.onnx`, bytes: onnx },
  graph: { name: `${base}.graph.onnx`, bytes: graph },
  f16: { name: `${base}.weights.f16`, bytes: f16 },
  f32: { name: `${base}.weights.f32`, bytes: f16 * 2 },
});
const MODELS = {
  durationPredictor: model('duration_predictor', 3_700_147, 248_870, 1_729_412),
  textEncoder: model('text_encoder', 36_416_150, 422_962, 18_001_920),
  vectorEstimator: model('vector_estimator', 256_534_781, 508_835, 128_026_898),
  vocoder: model('vocoder', 101_424_195, 77_364, 50_676_836),
};
export type ModelKind = keyof typeof MODELS;
export const MODEL_KINDS = Object.keys(MODELS) as ModelKind[];
const ALL = Object.values(MODELS);

/** 서버가 주는 fp16 묶음의 내려받을 임시 주소(GET /v2/reading/voice-model, SOMA-747). */
export type VoiceModelFiles = Filled<Omit<Schema<'ModelResponse'>, 'files'> & {
  files: Pick<Schema<'FileResponse'>, 'name' | 'bytes' | 'url'>[];
}>;

let voiceModelSource: (() => Promise<VoiceModelFiles>) | null = null;
/** 서버가 묶음이 없다고 답했다. 앱을 다시 켤 때까지 원본(fp32)을 받는다. */
let bundleMissing = false;

/** 앱이 시작할 때 서버 요청 함수를 꽂는다. 꽂지 않으면 fp16 묶음을 쓰지 않는다(시험·옛 화면). */
export function setVoiceModelSource(source: (() => Promise<VoiceModelFiles>) | null): void {
  voiceModelSource = source;
  bundleMissing = false;
}

/** fp16 묶음을 받을 수 있는지 — 서버 요청 함수가 꽂혀 있고, 서버가 묶음이 없다고 한 적이 없어야 한다. */
export const fp16Available = (): boolean => voiceModelSource !== null && !bundleMissing;

/** 지금 쓸 묶음. 이미 fp32 를 받아 둔 기기는 그대로 쓰고, 새로 받는 기기는 fp16 묶음을 받을 수 있으면 그걸 받는다. */
export const activeVariant = (): Variant => (assetsPresent('fp32') || !fp16Available() ? 'fp32' : 'fp16');

/** 실패해도 되는 파일 일. 못 했으면 null. */
function tried<T>(run: () => T): T | null {
  try {
    return run();
  } catch {
    return null;
  }
}
const discard = (item: File | Directory) => tried(() => item.exists && item.delete());
/** 없으면 null. */
const sizeOf = (file: File) => tried(() => (file.exists ? (file.size ?? 0) : null));

const dirFor = (variant: Variant) => new Directory(Paths.document, `supertonic-${variant}`);
const complete = (file: File, bytes: number) => file.exists && (file.size ?? 0) >= bytes;
const has = (dir: Directory, { name, bytes }: Asset) => complete(new File(dir, name), bytes);
const ready = (dir: Directory, variant: Variant, m: (typeof ALL)[number]) =>
  (variant === 'fp32' ? [m.onnx] : [m.graph, m.f32]).every((file) => has(dir, file));

/** 목소리 스타일은 작아서 필요할 때 따로 받는다. 여기서는 모델만 검사한다. */
export function assetsPresent(variant: Variant): boolean {
  const dir = dirFor(variant);
  return dir.exists && ALL.every((m) => ready(dir, variant, m));
}

/** 받을 파일. 원본은 받아 둔 것까지 넣어 전체 양으로 보이고, fp16 은 아직 준비되지 않은 모델 것만 넣는다(풀어 둔 가중치는 다시 받지 않는다). */
const filesFor = (dir: Directory, variant: Variant, urls?: Map<string, string>): Asset[] =>
  ALL.flatMap((m) => {
    if (variant === 'fp32') return [m.onnx];
    if (ready(dir, variant, m)) return [];
    // 가중치를 풀어 둔 채 구조 파일만 없어도 서버의 두 주소가 모두 있는 묶음만 쓴다.
    if (urls && (!urls.get(m.graph.name) || !urls.get(m.f16.name))) throw switchToOriginal();
    return has(dir, m.f32) ? [m.graph] : [m.graph, m.f16];
  });

/** 아직 받지 않은 양. 받아 둔 파일과 이어받을 조각만큼 뺀다. */
const missingIn = (dir: Directory, files: Asset[]) =>
  missingBytes(
    files.map((file) => ({
      expectedBytes: file.bytes,
      presentBytes: has(dir, file) ? file.bytes : (sizeOf(new File(dir, `${file.name}.part`)) ?? 0),
    })),
  );

/** 처음 내려받을 때 보여 줄 용량(모델 4개). 이동통신이면 확인을 받는다(reading.cast). */
export const modelDownloadBytes = (variant: Variant): number =>
  ALL.reduce((sum, m) => sum + (variant === 'fp32' ? m.onnx.bytes : m.graph.bytes + m.f16.bytes), 0);

/**
 * 아직 받아야 할 모델 용량(SOMA-772). 0 이면 이동통신에서도 묻지 않는다. Wi-Fi 미리 받기가 중간에 끊긴 기기에 전체 379.6MB 를 다시
 * 받는다고 묻지 않게 실행 화면이 이 값을 쓴다.
 */
export function missingModelBytes(variant: Variant): number {
  return tried(() => {
    const dir = dirFor(variant);
    return dir.exists ? missingIn(dir, filesFor(dir, variant)) : null;
  }) ?? modelDownloadBytes(variant);
}

/** 받아 둔 모델을 지워 공간을 돌려준다 — 앱 목소리를 못 쓰는 기기(voice-capability). 없으면 아무것도 하지 않는다. */
export function removeDownloadedAssets(variant: Variant): void {
  tried(() => discard(dirFor(variant)));
}

/** 저장 공간이 모자란 것은 어디서 났든 그렇게 알린다. */
const failed = (cause: unknown, kind: VoiceErrorKind, message: string) =>
  new VoicePrepareError(voiceErrorKind(cause) === 'storage' ? 'storage' : kind, message, { cause });

/** 이제부터 원본을 쓴다. 크기가 두 배라 여기서 바로 받지 않고, 부르는 쪽이 activeVariant 로 다시 묻게 던진다. */
function switchToOriginal(cause?: unknown): VoicePrepareError {
  bundleMissing = true;
  return new VoicePrepareError('unknown', 'fp16 bundle unavailable', { cause });
}

/** 받을 fp16 파일의 임시 주소. */
async function bundleUrls(): Promise<Map<string, string>> {
  try {
    const model = await voiceModelSource!();
    return new Map(model.files.map((file) => [file.name, file.url]));
  } catch (cause) {
    const { status, code } = (cause ?? {}) as { status?: unknown; code?: unknown };
    // 위치가 없거나(503) 옛 서버인 경우만 원본으로 전환한다. 일시적 실패에는 같은 묶음으로 다시 시도한다.
    if (code === 'voice_model_unavailable' || status === 404) throw switchToOriginal(cause);
    throw new VoicePrepareError('network', 'voice model list failed', { cause });
  }
}

type ActiveDownload = { task: Legacy.DownloadResumable; stateFile: File; url: string; pausing: Promise<string | null> | null };
let active: ActiveDownload | null = null;

function watchAppState(): () => void {
  const sub = AppState.addEventListener('change', (next) => {
    const cur = active;
    if (next !== 'background' || !cur || cur.pausing) return;
    cur.pausing = cur.task
      .pauseAsync()
      .then((saved) => {
        const resumeData = saved?.resumeData ?? null;
        if (resumeData) tried(() => {
          if (!cur.stateFile.exists) cur.stateFile.create();
          cur.stateFile.writeSync(JSON.stringify({ url: cur.url, resumeData }));
        });
        return resumeData;
      })
      .catch(() => null);
  });
  return () => sub.remove();
}

function waitForActive(): Promise<void> {
  if (AppState.currentState === 'active') return Promise.resolve();
  return new Promise((resolve) => {
    const sub = AppState.addEventListener('change', (next) => {
      if (next !== 'active') return;
      sub.remove();
      resolve();
    });
  });
}

function readResume(stateFile: File, url: string): string | null {
  try {
    if (!stateFile.exists) return null;
    const saved = JSON.parse(stateFile.textSync());
    return saved?.url === url && typeof saved.resumeData === 'string' ? saved.resumeData : null;
  } catch {
    discard(stateFile);
    return null;
  }
}

/** 한 번의 받기. 배경으로 가 멈추면 돌아올 때까지 기다렸다 이어받는다. */
async function runDownload(
  url: string,
  part: File,
  stateFile: File,
  resumeData: string | null,
  onBytes: (bytes: number) => void,
): Promise<number> {
  let resume = resumeData;
  for (let round = 0; round < 50; round++) {
    const task = Legacy.createDownloadResumable(url, part.uri, {}, (d) => onBytes(d.totalBytesWritten), resume ?? undefined);
    const me: ActiveDownload = { task, stateFile, url, pausing: null };
    active = me;
    let result: Legacy.FileSystemDownloadResult | undefined;
    try {
      result = await task.downloadAsync();
    } finally {
      if (active === me) active = null;
    }
    if (result) return result.status;
    // 멈췄다(배경). 이어받기 값: 멈추며 받은 값 → Android 는 남은 조각 크기.
    const paused = me.pausing ? await me.pausing : null;
    const partBytes = sizeOf(part);
    resume = Platform.OS === 'android' ? (partBytes ? String(partBytes) : null) : paused;
    await waitForActive();
  }
  throw new VoicePrepareError('network', 'download paused too many times');
}

// 모자란 조각은 Android에서 이어받고, 깨진 조각은 버린다. 다 받은 것만 옮긴 뒤 이어받기 정보를 지운다.
async function fetchModel(dir: Directory, { name, bytes }: Asset, url: string, progress: DownloadProgress, emit: () => void): Promise<void> {
  const target = new File(dir, name);
  if (complete(target, bytes)) return progress.complete(name);
  if (target.exists) target.delete();
  const part = new File(dir, `${name}.part`);
  const saved = new File(dir, `${name}.resume`);
  const finish = () => {
    part.moveSync(target);
    discard(saved);
    progress.complete(name);
    emit();
  };
  const onBytes = (got: number) => {
    progress.update(name, got);
    emit();
  };
  for (let attempt = 0; attempt < 3; attempt++) {
    const plan = planModelDownload({
      platform: Platform.OS,
      expectedBytes: bytes,
      partBytes: sizeOf(part),
      savedResumeData: readResume(saved, url),
    });
    if (plan.action === 'finalize') return finish();
    if (plan.discardPart && part.exists) part.delete();
    if (!plan.resumeData) {
      discard(saved);
      progress.reset(name);
    }
    let status: number;
    try {
      status = await runDownload(url, part, saved, plan.resumeData, onBytes);
    } catch (cause) {
      discard(saved);
      // iOS의 임시 파일이 지워졌으면 처음부터 한 번 더 받는다.
      if (plan.resumeData && Platform.OS !== 'android' && attempt === 0) continue;
      throw failed(cause, 'network', `download failed: ${name}`);
    }
    const check = checkDownloaded({ expectedBytes: bytes, actualBytes: sizeOf(part) ?? 0, status });
    if (check === 'ok') return finish();
    if (check === 'corrupt') {
      if (part.exists) part.delete();
      discard(saved);
      progress.reset(name);
    }
  }
  throw new VoicePrepareError('network', `download incomplete: ${name}`);
}

/** fp16 가중치를 조각으로 읽어 fp32 로 늘려 쓴다. `.part` 에 다 쓴 뒤에만 제자리로 옮긴다. */
async function unpack(src: File, dst: File): Promise<void> {
  const part = new File(dst.parentDirectory, `${dst.name}.part`);
  if (part.exists) part.delete();
  part.create();
  const reader = src.open();
  const writer = part.open();
  try {
    for (;;) {
      const chunk = reader.readBytesSync(FP16_UNPACK_CHUNK);
      if (chunk.byteLength === 0) break;
      writer.writeBytesSync(halfToFloatBytes(chunk));
      // 화면이 멈추지 않게 조각마다 한 번 양보한다.
      await new Promise((r) => setTimeout(r, 0));
    }
  } finally {
    reader.close();
    writer.close();
  }
  if (dst.exists) dst.delete();
  part.moveSync(dst);
}

/** 작은 JSON 을 받아 읽는다. 받아 둔 것이 깨졌으면 지우고 한 번 다시 받는다. */
async function readJson(dir: Directory, path: string): Promise<any> {
  const name = path.split('/').at(-1)!;
  const file = new File(dir, name);
  for (let attempt = 0; ; attempt++) {
    if (!complete(file, 1000)) {
      if (file.exists) file.delete();
      try {
        await File.downloadFileAsync(`${SUPERTONE}/${path}`, file);
      } catch (cause) {
        throw failed(cause, 'network', `download failed: ${name}`);
      }
    }
    try {
      return JSON.parse(await file.text());
    } catch (cause) {
      discard(file);
      if (attempt >= 1) throw new VoicePrepareError('parse', `bad json: ${name}`, { cause });
    }
  }
}

/** 목소리 스타일(프리셋)만 받아 읽는다. 모델과 달리 작아서(수십 KB) 배역마다 그때그때 받는다. */
export async function downloadVoiceStyle(variant: Variant, preset: string): Promise<any> {
  const dir = dirFor(variant);
  if (!dir.exists) dir.create({ intermediates: true });
  return readJson(dir, `voice_styles/${preset}.json`);
}

/** 모델 파일의 file:// 주소와 읽은 JSON 셋. */
export type VoiceAssets = { modelPaths: Record<ModelKind, string>; cfgs: any; indexer: number[]; style: any };

export async function downloadAssets(
  variant: Variant,
  preset: string,
  onProgress: (progress: VoiceProgress) => void = () => {},
): Promise<VoiceAssets> {
  const dir = dirFor(variant);
  // 풀어 둔 묶음이 다 있으면 서버에 묻지 않는다.
  const urls = variant === 'fp16' && !assetsPresent(variant) ? await bundleUrls() : undefined;
  if (!dir.exists) dir.create({ intermediates: true });
  const files = filesFor(dir, variant, urls);

  // 받는 양에 풀 자리(fp16 의 두 배)까지 비어 있어야 한다. 남은 공간을 모르면(0) 막지 않는다.
  const neededBytes = missingIn(dir, files) + ALL.reduce((sum, m) => sum + (files.includes(m.f16) ? m.f32.bytes : 0), 0);
  const free = tried(() => Paths.availableDiskSpace);
  if (!hasEnoughSpace({ freeBytes: typeof free === 'number' && free > 0 ? free : null, neededBytes })) {
    throw new VoicePrepareError('storage', 'not enough space', { neededBytes });
  }

  const progress = createDownloadProgress(files);
  let lastEmit = 0;
  const emit = (force = false) => {
    // 다 받아 둔 기기에는 받기 단계를 보이지 않는다.
    if (neededBytes <= 0) return;
    const now = Date.now();
    if (!force && now - lastEmit < 250) return;
    lastEmit = now;
    onProgress({ phase: 'download', ...progress.snapshot() });
  };
  const stopWatching = watchAppState();
  try {
    for (const file of files) if (has(dir, file)) progress.complete(file.name);
    emit(true); // 받기 시작 전에 카드부터 띄운다(이미 받아 둔 파일은 채운 채로)
    for (const file of files) {
      const url = urls ? urls.get(file.name)! : `${SUPERTONE}/onnx/${file.name}`;
      await fetchModel(dir, file, url, progress, emit);
      emit(true);
    }
  } finally {
    stopWatching();
  }

  if (variant === 'fp16') {
    for (const { f16, f32 } of ALL) {
      const packed = new File(dir, f16.name);
      if (!has(dir, f32)) {
        onProgress({ phase: 'unpack' });
        await unpack(packed, new File(dir, f32.name)).catch((e: unknown) => {
          throw failed(e, 'model_load', `unpack failed: ${f16.name}`);
        });
      }
      discard(packed);
    }
  }

  const pathOf = (kind: ModelKind) => new File(dir, MODELS[kind][variant === 'fp32' ? 'onnx' : 'graph'].name).uri;
  return {
    modelPaths: Object.fromEntries(MODEL_KINDS.map((kind) => [kind, pathOf(kind)])) as Record<ModelKind, string>,
    cfgs: await readJson(dir, 'onnx/tts.json'),
    indexer: await readJson(dir, 'onnx/unicode_indexer.json'),
    style: await readJson(dir, `voice_styles/${preset}.json`),
  };
}

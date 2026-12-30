import { sceneValueForSubmit } from '../upload-input.ts';
import type {
  BlockageCategory,
  BlockageDetail,
  ContinuePracticeBody,
  CreatePracticeBody,
  PracticeBlockage,
  PracticeScene,
} from './types.ts';

/**
 * 새 연습 시작·이어하기의 요청 본문(practice.start · practice.resume). 보내기와 실패 처리는 start-session 에 있다.
 *
 * 장면 세 칸과 막힘은 모두 선택이고, 고르지 않으면 '그 외/그 외'(막힘 미특정)로 간다.
 */
export const SCENE_MAX = 300;
export const BLOCKAGE_NOTE_MAX = 500;

export type SceneDraft = {
  situation: string;
  character: string;
  goal: string;
};

export type BlockageDraft = {
  category: BlockageCategory | null;
  detail: BlockageDetail | null;
  note: string;
};

export const emptySceneDraft: SceneDraft = { situation: '', character: '', goal: '' };
export const emptyBlockageDraft: BlockageDraft = { category: null, detail: null, note: '' };

/** 서버가 422로 막기 전에 화면이 먼저 막는다. 넘친 칸 이름을 돌려준다. */
export function sceneOverflow(scene: SceneDraft): keyof SceneDraft | null {
  if (scene.situation.trim().length > SCENE_MAX) return 'situation';
  if (scene.character.trim().length > SCENE_MAX) return 'character';
  if (scene.goal.trim().length > SCENE_MAX) return 'goal';
  return null;
}

export function blockageNoteOverflow(blockage: BlockageDraft): boolean {
  return blockage.note.trim().length > BLOCKAGE_NOTE_MAX;
}

/** 비운 칸은 빈 문자열로 간다 — 자리표시자를 만들지 않는다(ADR-021 개정). */
function normalizeScene(scene: SceneDraft): PracticeScene {
  return {
    situation: sceneValueForSubmit(scene.situation),
    character: sceneValueForSubmit(scene.character),
    goal: sceneValueForSubmit(scene.goal),
  };
}

function normalizeBlockage(blockage: BlockageDraft): PracticeBlockage {
  return {
    category: blockage.category ?? '그 외',
    detail: blockage.detail ?? '그 외',
    note: blockage.note.trim() || null,
  };
}

/** 묶음 제목 상한 — 서버의 묶음 제목 PATCH 와 같다(SOMA-671). */
export const PRACTICE_TITLE_MAX = 200;

/** 새 연습 화면의 올리기 옵션(P3.26). */
export type UploadOptions = { purgeAfterAnalysis: boolean; faceMosaic: boolean };

/** 고른 영상으로 시작할 내용. 새 연습 화면이 만들고, 기다리는 업로드는 이것을 그대로 기기에 남겼다가 시작한다. */
export type VideoStart = {
  /** 이어하기면 그 묶음, 새 연습이면 null. */
  continueFrom: { rootId: string; practiceId: string } | null;
  scene: SceneDraft;
  blockage: BlockageDraft;
  title?: string;
  /** 대본에서 왔으면 그 대본 — 시작한 뒤에 「코칭 받음」으로 적는다. */
  scriptId?: string;
  options?: UploadOptions | null;
};

type StartInput = { requestId: string; videoId: string } & Pick<VideoStart, 'scene' | 'blockage' | 'options'>;

/**
 * 이어하기(다음 테이크) 본문. 앱은 늘 새로 고른 video_id를 싣는다(SOMA-672). 서버는 video_id를 빼면
 * 이전 회차의 영상을 쓰지만, 앱은 그 길을 쓰지 않는다. 옵션은 켠 것만 싣는다.
 */
export function buildContinueBody(input: StartInput) {
  return {
    request_id: input.requestId,
    video_id: input.videoId,
    scene: normalizeScene(input.scene),
    blockage: normalizeBlockage(input.blockage),
    ...(input.options?.faceMosaic ? { face_mosaic: true } : null),
    ...(input.options?.purgeAfterAnalysis ? { purge_video_after_coaching: true } : null),
  } satisfies ContinuePracticeBody;
}

/** 새 연습 본문. 비운 제목은 싣지 않는다 — 노트 첫 줄이 제목이 된다. */
export function buildStartBody(input: StartInput & Pick<VideoStart, 'title'>): CreatePracticeBody {
  const title = input.title?.trim();
  return { ...buildContinueBody(input), ...(title ? { title } : null) };
}
